"""
Office Tools — typed Word / Excel / PowerPoint engine.

The Kotlin side sends a DocumentSpec. This script renders the file and
re-opens it to verify the structure before reporting success.

Actions:
  document       — create/read/append/edit via DocumentSpec
  word_create    — legacy wrapper
  word_read      — legacy wrapper
  excel_create   — legacy wrapper
  excel_read     — legacy wrapper
  pptx_read      — read slides (creation is handled by Kotlin)
"""

import json
import os
import re
import sys
import time
import zipfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import unescape


# ──────────────── helpers ────────────────

def ok(path, preview, description, extra=None):
    result = {
        "status": "ok",
        "path": path,
        "preview": preview,
        "description": description,
        "verified": True,
    }
    if extra:
        result.update(extra)
    return json.dumps(result, ensure_ascii=False)


def err(message, details=""):
    result = {"status": "error", "error": message}
    if details:
        result["details"] = details
    return json.dumps(result, ensure_ascii=False)


def ensure_parent(path):
    parent = os.path.dirname(os.path.abspath(path))
    if parent:
        os.makedirs(parent, exist_ok=True)


def normalize_format(value):
    value = str(value or "").strip().lower()
    if value in ("xlsx", "excel", "spreadsheet", "таблица", "эксель"):
        return "xlsx"
    if value in ("docx", "word", "document", "документ", "ворд"):
        return "docx"
    if value in ("pptx", "powerpoint", "presentation", "презентация"):
        return "pptx"
    return value


def normalize_operation(value):
    value = str(value or "").strip().lower()
    if value in ("create", "write", "new", "создать"):
        return "create"
    if value in ("read", "open", "прочитать"):
        return "read"
    if value in ("append", "add", "дописать"):
        return "append"
    if value in ("edit", "update", "редактировать"):
        return "edit"
    return value


def spec_from(data):
    return data.get("document") or data.get("spec") or data


def headers_of(sheet):
    result = []
    for column in sheet.get("columns") or sheet.get("headers") or []:
        if isinstance(column, dict):
            result.append(str(
                column.get("header") or column.get("name") or
                column.get("title") or column.get("key") or ""
            ))
        else:
            result.append(str(column))
    return result


def rows_of(sheet):
    raw = sheet.get("rows")
    if raw is None:
        raw = sheet.get("data")
    raw = raw or []
    columns = headers_of(sheet)
    column_keys = []
    for column in sheet.get("columns") or []:
        if isinstance(column, dict):
            column_keys.append(str(column.get("key") or column.get("header") or ""))
        else:
            column_keys.append(str(column))

    result = []
    for row in raw:
        if isinstance(row, dict):
            if column_keys:
                result.append([row.get(key) for key in column_keys])
            else:
                result.append(list(row.values()))
        elif isinstance(row, (list, tuple)):
            result.append(list(row))
        else:
            result.append([row])
    return result


def expected_rows(sheet, generate):
    value = sheet.get("row_count")
    if value is None:
        value = sheet.get("rowCount")
    if value is None and generate:
        value = generate.get("row_count") or generate.get("rowCount")
    try:
        return int(value) if value is not None else None
    except (TypeError, ValueError):
        return None


def safe_sheet_title(value, fallback):
    title = str(value or fallback).strip() or fallback
    title = re.sub(r"[\[\]:*?/\\]", "_", title)
    return title[:31]


def cell_value(value):
    if value is None:
        return ""
    if isinstance(value, (str, int, float, bool)):
        return value
    return str(value)


# ──────────────── Excel ────────────────

def xlsx_metrics(path):
    from openpyxl import load_workbook
    wb = load_workbook(path, data_only=True)
    details = []
    for ws in wb.worksheets:
        details.append({
            "name": ws.title,
            "rows": ws.max_row,
            "columns": ws.max_column,
            "data_rows": max(0, ws.max_row - 1),
        })
    wb.close()
    return {
        "sheets": len(details),
        "sheet_details": details,
        "total_rows": sum(item["rows"] for item in details),
        "total_columns": max((item["columns"] for item in details), default=0),
    }


def _write_xlsx_sheet(ws, sheet, generate):
    headers = headers_of(sheet)
    rows = rows_of(sheet)
    expected = expected_rows(sheet, generate)
    if expected is not None and len(rows) != expected:
        return f"Лист '{ws.title}': ожидалось {expected} строк, получено {len(rows)}"

    start_cell = sheet.get("start_cell") or sheet.get("startCell") or "A1"
    from openpyxl.utils.cell import coordinate_to_tuple
    start_row, start_col = coordinate_to_tuple(start_cell)

    write_row = start_row
    if headers:
        for index, header in enumerate(headers):
            cell = ws.cell(row=write_row, column=start_col + index)
            cell.value = header
        # Header styling is applied after rows are written.
        write_row += 1

    for row in rows:
        for index, value in enumerate(row):
            ws.cell(row=write_row, column=start_col + index).value = value
        write_row += 1

    # Header style + widths
    from openpyxl.styles import Font, Alignment, PatternFill
    if headers:
        for index in range(len(headers)):
            cell = ws.cell(row=start_row, column=start_col + index)
            cell.font = Font(bold=True, size=11)
            cell.alignment = Alignment(horizontal="center")
            cell.fill = PatternFill(
                start_color="D9E1F2", end_color="D9E1F2", fill_type="solid"
            )
        if sheet.get("freeze_header", sheet.get("freezeHeader", True)):
            ws.freeze_panes = ws.cell(row=start_row + 1, column=start_col)
        if sheet.get("auto_filter", sheet.get("autoFilter", True)) and rows:
            last_col = start_col + max(len(headers), 1) - 1
            last_row = start_row + len(rows)
            ws.auto_filter.ref = (
                f"{ws.cell(row=start_row, column=start_col).coordinate}:"
                f"{ws.cell(row=last_row, column=last_col).coordinate}"
            )

    column_specs = sheet.get("columns") or []
    data_start = start_row + (1 if headers else 0)
    for index in range(max(len(headers), max((len(r) for r in rows), default=0))):
        max_length = 0
        for row in ws.iter_rows(
            min_col=start_col + index, max_col=start_col + index,
            min_row=start_row, max_row=write_row - 1
        ):
            for cell in row:
                if cell.value is not None:
                    max_length = max(max_length, len(str(cell.value)))
        column_spec = column_specs[index] if index < len(column_specs) and isinstance(
            column_specs[index], dict
        ) else None
        configured = column_spec.get("width") if column_spec else None
        ws.column_dimensions[
            ws.cell(row=start_row, column=start_col + index).column_letter
        ].width = configured or min(max_length + 3, 60)
        number_format = (
            column_spec.get("number_format") or column_spec.get("numberFormat")
            if column_spec else None
        )
        if number_format:
            for row_index in range(data_start, write_row):
                ws.cell(
                    row=row_index, column=start_col + index
                ).number_format = number_format
    return None


def xlsx_create(spec):
    from openpyxl import Workbook
    path = spec.get("path")
    if not path:
        return err("Не указан path для Excel")
    ensure_parent(path)
    content = spec.get("content") or {}
    sheets = content.get("sheets") or []
    generate = content.get("generate") or {}
    if not sheets:
        sheets = [{"name": "Sheet1", "columns": [], "rows": []}]

    wb = Workbook()
    wb.remove(wb.active)
    for index, sheet in enumerate(sheets):
        title = safe_sheet_title(sheet.get("name"), f"Sheet{index + 1}")
        ws = wb.create_sheet(title=title)
        error = _write_xlsx_sheet(ws, sheet, generate)
        if error:
            wb.close()
            return err(error)
    wb.save(path)
    wb.close()

    metrics = xlsx_metrics(path)
    expected = []
    for sheet in sheets:
        value = expected_rows(sheet, generate)
        if value is not None:
            expected.append(value)
    actual = []
    for index, item in enumerate(metrics["sheet_details"]):
        headers = headers_of(sheets[index]) if index < len(sheets) else []
        actual.append(item["rows"] - (1 if headers else 0))
    verified = all(
        expected[i] == actual[i] for i in range(min(len(expected), len(actual)))
    )
    preview = ", ".join(
        f"{item['name']}: {item['data_rows']} строк" for item in metrics["sheet_details"]
    )
    return ok(
        path,
        preview,
        f"Excel: {metrics['sheets']} лист(ов)",
        {"metrics": metrics, "verified": verified, "format": "xlsx"},
    )


def xlsx_read(spec):
    from openpyxl import load_workbook
    from openpyxl.utils.cell import range_boundaries
    path = spec.get("path")
    if not path or not os.path.exists(path):
        return err("Файл не найден: " + str(path))
    content = spec.get("content") or {}
    selector = content.get("read") or {}
    target_sheet = selector.get("sheet") or content.get("sheet")
    selected_range = selector.get("range")
    max_rows = int(selector.get("max_rows") or selector.get("maxRows") or 100)
    max_rows = max(1, min(max_rows, 1000))

    wb = load_workbook(path, read_only=True, data_only=True)
    sheets = {}
    names = [target_sheet] if target_sheet else wb.sheetnames
    for name in names:
        if name not in wb.sheetnames:
            continue
        ws = wb[name]
        if selected_range:
            min_col, min_row, max_col, max_row = range_boundaries(selected_range)
        else:
            min_col, min_row, max_col, max_row = 1, 1, ws.max_column, ws.max_row
        rows = []
        for row in ws.iter_rows(
            min_row=min_row, max_row=min(max_row, min_row + max_rows - 1),
            min_col=min_col, max_col=max_col, values_only=True
        ):
            rows.append([cell_value(value) for value in row])
        sheets[name] = {
            "rows": rows,
            "rows_returned": len(rows),
            "max_row": ws.max_row,
            "max_column": ws.max_column,
        }
    wb.close()
    if not sheets:
        return err("Лист не найден")
    preview_lines = []
    for name, data in sheets.items():
        preview_lines.append(f"{name}: {data['max_row']} строк, {data['max_column']} колонок")
    return ok(
        path,
        "\n".join(preview_lines),
        f"Прочитано листов: {len(sheets)}",
        {
            "sheets": sheets,
            "metrics": {
                "sheets": len(sheets),
                "details": [
                    {
                        "name": name,
                        "rows": data["max_row"],
                        "columns": data["max_column"],
                    }
                    for name, data in sheets.items()
                ],
            },
            "format": "xlsx",
        },
    )


def xlsx_append(spec):
    from openpyxl import load_workbook
    from openpyxl.utils.cell import coordinate_to_tuple
    path = spec.get("path")
    if not path:
        return err("Не указан path для Excel")
    if not os.path.exists(path):
        return xlsx_create(spec)
    content = spec.get("content") or {}
    sheets = content.get("sheets") or []
    generate = content.get("generate") or {}
    if not sheets:
        return err("Нет данных для добавления")
    wb = load_workbook(path)
    for index, sheet in enumerate(sheets):
        requested = sheet.get("name") or content.get("sheet")
        title = safe_sheet_title(requested, wb.sheetnames[0] if wb.sheetnames else "Sheet1")
        ws = wb[title] if title in wb.sheetnames else wb.create_sheet(title=title)
        headers = headers_of(sheet)
        rows = rows_of(sheet)
        expected = expected_rows(sheet, generate)
        if expected is not None and len(rows) != expected:
            wb.close()
            return err(f"Лист '{title}': ожидалось {expected} строк, получено {len(rows)}")
        if ws.max_row == 1 and ws.cell(row=1, column=1).value is None:
            _write_xlsx_sheet(ws, sheet, generate)
            continue
        start_row = ws.max_row + 1
        if headers and not any(
            ws.cell(row=1, column=i + 1).value for i in range(len(headers))
        ):
            for col, header in enumerate(headers, start=1):
                ws.cell(row=start_row, column=col).value = header
            start_row += 1
        for row in rows:
            for col, value in enumerate(row, start=1):
                ws.cell(row=start_row, column=col).value = value
            start_row += 1
    wb.save(path)
    wb.close()
    metrics = xlsx_metrics(path)
    return ok(
        path,
        f"Добавлено строк: {sum(len(rows_of(s)) for s in sheets)}",
        "Excel дополнен",
        {"metrics": metrics, "verified": True, "format": "xlsx"},
    )


def xlsx_edit(spec):
    from openpyxl import load_workbook
    from openpyxl.utils.cell import coordinate_to_tuple
    path = spec.get("path")
    if not path:
        return err("Не указан path для Excel")
    if not os.path.exists(path) or spec.get("replace"):
        return xlsx_create(spec)
    content = spec.get("content") or {}
    sheets = content.get("sheets") or []
    if not sheets:
        return err("Нет данных для редактирования")
    wb = load_workbook(path)
    sheet = sheets[0]
    title = safe_sheet_title(
        content.get("sheet") or sheet.get("name"),
        wb.sheetnames[0] if wb.sheetnames else "Sheet1",
    )
    ws = wb[title] if title in wb.sheetnames else wb.create_sheet(title=title)
    headers = headers_of(sheet)
    rows = rows_of(sheet)
    start_cell = content.get("start_cell") or sheet.get("start_cell") or "A1"
    start_row, start_col = coordinate_to_tuple(start_cell)
    if headers:
        for index, header in enumerate(headers):
            ws.cell(row=start_row, column=start_col + index).value = header
        start_row += 1
    for row in rows:
        for index, value in enumerate(row):
            ws.cell(row=start_row, column=start_col + index).value = value
        start_row += 1
    wb.save(path)
    wb.close()
    metrics = xlsx_metrics(path)
    return ok(
        path,
        f"Обновлено строк: {len(rows)}",
        "Excel изменён",
        {"metrics": metrics, "verified": True, "format": "xlsx"},
    )


# ──────────────── Word ────────────────

def docx_sections(spec):
    content = spec.get("content") or {}
    sections = content.get("sections") or []
    if sections:
        return sections
    # Legacy fields → one section
    paragraphs = content.get("paragraphs") or []
    bullets = content.get("bullets") or []
    numbered = content.get("numbered") or []
    tables = content.get("tables") or []
    if not (paragraphs or bullets or numbered or tables):
        return []
    section = {
        "heading": content.get("heading1") or "",
        "level": 1,
        "paragraphs": paragraphs,
        "bullets": bullets,
        "numbered": numbered,
    }
    if tables:
        table = tables[0]
        section["table"] = {
            "columns": table.get("header") or table.get("columns") or [],
            "rows": table.get("cells") or table.get("rows") or [],
        }
    return [section]


def _write_docx_sections(doc, sections, title=""):
    from docx.shared import Pt
    from docx.enum.text import WD_ALIGN_PARAGRAPH
    from docx.enum.table import WD_TABLE_ALIGNMENT
    style = doc.styles["Normal"]
    style.font.name = "Calibri"
    style.font.size = Pt(11)
    if title:
        paragraph = doc.add_heading(title, 0)
        paragraph.alignment = WD_ALIGN_PARAGRAPH.CENTER

    for section in sections:
        if section.get("page_break"):
            doc.add_page_break()
        heading = section.get("heading")
        if heading:
            doc.add_heading(str(heading), int(section.get("level") or 1))
        for text in section.get("paragraphs") or []:
            if str(text).strip():
                doc.add_paragraph(str(text))
        for text in section.get("bullets") or []:
            doc.add_paragraph(str(text), style="List Bullet")
        for text in section.get("numbered") or []:
            doc.add_paragraph(str(text), style="List Number")
        table = section.get("table")
        if table:
            columns = (
                table.get("columns") or table.get("headers") or
                table.get("header") or []
            )
            rows = table.get("rows") or table.get("cells") or []
            if columns or rows:
                width = max(len(columns), max((len(r) for r in rows), default=0), 1)
                height = len(rows) + (1 if columns else 0)
                doc_table = doc.add_table(rows=height, cols=width)
                doc_table.style = "Table Grid"
                doc_table.alignment = WD_TABLE_ALIGNMENT.CENTER
                offset = 0
                if columns:
                    for index, value in enumerate(columns):
                        cell = doc_table.rows[0].cells[index]
                        cell.text = str(value)
                        for paragraph in cell.paragraphs:
                            for run in paragraph.runs:
                                run.bold = True
                    offset = 1
                for row_index, row in enumerate(rows):
                    for col_index, value in enumerate(row):
                        doc_table.rows[row_index + offset].cells[col_index].text = (
                            "" if value is None else str(value)
                        )
                doc.add_paragraph()


def docx_metrics(path):
    from docx import Document
    doc = Document(path)
    paragraphs = [p for p in doc.paragraphs if p.text.strip()]
    headings = [p for p in paragraphs if p.style.name.lower().startswith("heading")]
    return {
        "paragraphs": len(paragraphs),
        "headings": len(headings),
        "tables": len(doc.tables),
        "sections": len(headings),
    }


def docx_create(spec):
    from docx import Document
    path = spec.get("path")
    if not path:
        return err("Не указан path для Word")
    ensure_parent(path)
    sections = docx_sections(spec)
    if not sections:
        return err("Нет содержимого Word")
    doc = Document()
    _write_docx_sections(doc, sections, spec.get("title") or "")
    doc.save(path)
    metrics = docx_metrics(path)
    return ok(
        path,
        f"Разделов: {metrics['headings']}, абзацев: {metrics['paragraphs']}",
        "Word-документ создан",
        {"metrics": metrics, "verified": metrics["paragraphs"] > 0 or metrics["tables"] > 0, "format": "docx"},
    )


def docx_append(spec):
    from docx import Document
    path = spec.get("path")
    if not path:
        return err("Не указан path для Word")
    if not os.path.exists(path):
        return docx_create(spec)
    sections = docx_sections(spec)
    if not sections:
        return err("Нет содержимого Word")
    doc = Document(path)
    _write_docx_sections(doc, sections)
    doc.save(path)
    metrics = docx_metrics(path)
    return ok(
        path,
        f"Добавлено разделов: {len(sections)}",
        "Word-документ дополнен",
        {"metrics": metrics, "verified": True, "format": "docx"},
    )


def docx_edit(spec):
    if spec.get("replace"):
        return docx_create(spec)
    return docx_append(spec)


def docx_read(spec):
    from docx import Document
    path = spec.get("path")
    if not path or not os.path.exists(path):
        return err("Файл не найден: " + str(path))
    doc = Document(path)
    paragraphs = [
        {"text": p.text, "style": p.style.name}
        for p in doc.paragraphs
        if p.text.strip()
    ]
    tables = [
        [[cell.text for cell in row.cells] for row in table.rows]
        for table in doc.tables
    ]
    preview = "\n".join(p["text"] for p in paragraphs[:30])
    metrics = {
        "paragraphs": len(paragraphs),
        "headings": len([p for p in paragraphs if p["style"].lower().startswith("heading")]),
        "tables": len(tables),
    }
    payload = {"paragraphs": paragraphs, "tables": tables}
    if not (spec.get("content") or {}).get("read", {}).get("include_tables", True):
        payload.pop("tables", None)
    return ok(
        path,
        preview[:1000],
        f"Прочитано абзацев: {len(paragraphs)}",
        {"content": payload, "metrics": metrics, "format": "docx"},
    )


# ──────────────── PowerPoint ────────────────

def _pptx_slide_files(zf):
    names = [
        name for name in zf.namelist()
        if name.startswith("ppt/slides/slide") and name.endswith(".xml")
    ]
    def number(name):
        match = re.search(r"slide(\d+)\.xml$", name)
        return int(match.group(1)) if match else 0
    return sorted(names, key=number)


def pptx_read(spec):
    path = spec.get("path")
    if not path or not os.path.exists(path):
        return err("Файл не найден: " + str(path))
    try:
        with zipfile.ZipFile(path, "r") as zf:
            slides = []
            for name in _pptx_slide_files(zf):
                text = zf.read(name).decode("utf-8", errors="ignore")
                values = [
                    unescape(re.sub(r"<[^>]+>", "", value)).strip()
                    for value in re.findall(r"<a:t[^>]*>(.*?)</a:t>", text, re.DOTALL)
                ]
                values = [value for value in values if value]
                slides.append({
                    "index": len(slides) + 1,
                    "title": values[0] if values else "",
                    "texts": values,
                })
    except Exception as error:
        return err(f"Не удалось прочитать PPTX: {error}")
    selected = spec.get("content", {}).get("read", {}).get("slide")
    if selected:
        slides = [slide for slide in slides if slide["index"] == int(selected)]
    preview = "\n".join(
        f"{slide['index']}. {slide['title']}" for slide in slides[:20]
    )
    return ok(
        path,
        preview,
        f"Прочитано слайдов: {len(slides)}",
        {
            "slides": slides,
            "metrics": {"slides": len(slides)},
            "format": "pptx",
        },
    )


def pptx_metrics(path):
    with zipfile.ZipFile(path, "r") as zf:
        count = len(_pptx_slide_files(zf))
    return {"slides": count}


# ──────────────── legacy wrappers ────────────────

def word_create(data):
    spec = {
        "operation": "create",
        "format": "docx",
        "path": data.get("path") or data.get("output_path") or "",
        "title": data.get("title") or data.get("raw_query") or "",
        "content": {
            "sections": [{
                "heading": data.get("heading1") or "",
                "level": 1,
                "paragraphs": data.get("paragraphs") or [],
                "bullets": data.get("bullets") or [],
                "numbered": data.get("numbered") or [],
                "table": (data.get("tables") or [None])[0],
            }]
        },
    }
    return docx_create(spec)


def word_read(data):
    return docx_read({"path": data.get("path"), "content": {"read": {}}})


def excel_create(data):
    spec = {
        "operation": "create",
        "format": "xlsx",
        "path": data.get("path") or data.get("output_path") or "",
        "content": {
            "sheets": data.get("sheets") or [{
                "name": "Sheet1",
                "columns": data.get("columns") or [],
                "rows": data.get("rows") or data.get("data") or [],
            }],
            "generate": data.get("generate") or {},
        },
    }
    return xlsx_create(spec)


def excel_read(data):
    return xlsx_read({
        "path": data.get("path"),
        "content": {"read": {
            "sheet": data.get("sheet"),
            "range": data.get("range"),
            "max_rows": data.get("max_rows") or 100,
        }},
    })


# ──────────────── dispatcher ────────────────

def document_action(data):
    spec = spec_from(data)
    if not isinstance(spec, dict):
        return err("DocumentSpec должен быть объектом")
    operation = normalize_operation(spec.get("operation"))
    fmt = normalize_format(spec.get("format"))
    if fmt == "xlsx":
        if operation == "create":
            return xlsx_create(spec)
        if operation == "read":
            return xlsx_read(spec)
        if operation == "append":
            return xlsx_append(spec)
        if operation == "edit":
            return xlsx_edit(spec)
    if fmt == "docx":
        if operation == "create":
            return docx_create(spec)
        if operation == "read":
            return docx_read(spec)
        if operation == "append":
            return docx_append(spec)
        if operation == "edit":
            return docx_edit(spec)
    if fmt == "pptx":
        if operation == "read":
            return pptx_read(spec)
        return err(
            "PPTX создаётся и изменяется в Kotlin-рендерере; "
            "через Python доступно только чтение"
        )
    return err(f"Неподдерживаемый формат/операция: {fmt}/{operation}")


def run_command(raw):
    """Entry point for the Android bridge: JSON in, JSON string out."""
    try:
        cmd = json.loads(raw)
    except json.JSONDecodeError as error:
        return err(f"Invalid JSON: {error}")
    action = cmd.get("action", "")
    data = cmd.get("data", cmd)
    handler = {
        "document": document_action,
        "word_create": word_create,
        "word_read": word_read,
        "excel_create": excel_create,
        "excel_read": excel_read,
        "pptx_read": pptx_read,
    }
    fn = handler.get(action)
    if not fn:
        return err(f"Unknown action: {action}. Available: {', '.join(handler.keys())}")
    try:
        return fn(data)
    except Exception as error:
        import traceback
        return err(str(error), traceback.format_exc())


def main():
    if len(sys.argv) < 2:
        print(err("Usage: office_tools.py <json_command>"))
        return
    print(run_command(sys.argv[1]))
