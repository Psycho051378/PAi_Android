"""Локальные операции с данными для навыка data.

Вызывается из Kotlin:
    Python.getInstance().getModule("data_tools").callAttr("run_command", json)

Поддерживает CSV, JSON, SQLite (только чтение), PDF (текст) и XLSX.
Ничего не отправляет в сеть. Пути уже проверены Kotlin-стороной: модуль
дополнительно запрещает выход за пределы разрешённого корня.
"""

import csv
import json
import os
import sqlite3
from collections import Counter

MAX_FILE_BYTES = 25 * 1024 * 1024
MAX_ROWS = 200
MAX_TEXT = 20000


def _ok(**payload):
    result = {"status": "ok"}
    result.update(payload)
    return json.dumps(result, ensure_ascii=False, default=str)


def _error(message):
    return json.dumps({"status": "error", "error": str(message)}, ensure_ascii=False)


def _check_file(path):
    if not path or not os.path.isfile(path):
        raise ValueError("Файл не найден: " + str(path))
    if os.path.getsize(path) > MAX_FILE_BYTES:
        raise ValueError("Файл больше 25 МБ")


def _cell(value):
    if value is None:
        return ""
    if isinstance(value, (str, int, float, bool)):
        return value
    return str(value)


def _csv_rows(path, delimiter=","):
    _check_file(path)
    with open(path, "r", encoding="utf-8-sig", newline="") as stream:
        sample = stream.read(4096)
        stream.seek(0)
        if delimiter == "," and sample.count(";") > sample.count(","):
            delimiter = ";"
        if delimiter not in (",", ";", "\t", "|"):
            delimiter = ","
        return list(csv.reader(stream, delimiter=delimiter))


def _table_payload(rows, offset=0, limit=MAX_ROWS):
    if not rows:
        return {"columns": [], "rows": [], "total_rows": 0, "truncated": False}
    columns = [str(cell).strip() or ("col" + str(i + 1)) for i, cell in enumerate(rows[0])]
    data = rows[1:]
    start = max(0, int(offset or 0))
    maximum = max(1, min(int(limit or MAX_ROWS), MAX_ROWS))
    window = data[start:start + maximum]
    return {
        "columns": columns,
        "rows": [[_cell(value) for value in row] for row in window],
        "total_rows": len(data),
        "truncated": start + len(window) < len(data),
    }


def csv_info(req):
    rows = _csv_rows(req.get("path"), req.get("delimiter") or ",")
    payload = _table_payload(rows, 0, 1)
    return _ok(
        columns=payload["columns"],
        total_rows=payload["total_rows"],
        column_count=len(payload["columns"]),
    )


def csv_read(req):
    rows = _csv_rows(req.get("path"), req.get("delimiter") or ",")
    payload = _table_payload(
        rows,
        req.get("offset") or 0,
        req.get("limit") or MAX_ROWS,
    )
    return _ok(**payload)


def _quote_identifier(name):
    return '"' + str(name).replace('"', '""') + '"'


def csv_query(req):
    sql = str(req.get("sql") or "").strip()
    if not sql:
        raise ValueError("Укажите sql")
    first = _first_keyword(sql)
    if first not in ("select", "with", "explain"):
        raise ValueError("Разрешены только SELECT/WITH/EXPLAIN-запросы")
    rows = _csv_rows(req.get("path"), req.get("delimiter") or ",")
    if not rows:
        raise ValueError("CSV пуст")
    columns = [str(cell).strip() or ("col" + str(i + 1)) for i, cell in enumerate(rows[0])]
    connection = sqlite3.connect(":memory:")
    try:
        cursor = connection.cursor()
        definitions = ", ".join(
            _quote_identifier(column) + " TEXT" for column in columns
        )
        cursor.execute("CREATE TABLE data (" + definitions + ")")
        placeholders = ", ".join("?" for _ in columns)
        insert_sql = "INSERT INTO data VALUES (" + placeholders + ")"
        for row in rows[1:]:
            values = [_cell(value) for value in row][:len(columns)]
            values += [""] * (len(columns) - len(values))
            cursor.execute(insert_sql, values)
        cursor.execute(sql, req.get("params") or [])
        result_columns = [item[0] for item in (cursor.description or [])]
        maximum = max(1, min(int(req.get("limit") or MAX_ROWS), MAX_ROWS))
        fetched = cursor.fetchmany(maximum + 1)
        truncated = len(fetched) > maximum
        fetched = fetched[:maximum]
        return _ok(
            columns=result_columns,
            rows=[[_cell(value) for value in row] for row in fetched],
            total_rows=len(fetched),
            truncated=truncated,
        )
    finally:
        connection.close()


def _csv_dict_rows(req, limit=20_000):
    rows = _csv_rows(req.get("path"), req.get("delimiter") or ",")
    if not rows:
        return [], []
    columns = [str(cell).strip() or ("col" + str(i + 1)) for i, cell in enumerate(rows[0])]
    body = rows[1:limit + 1]
    return columns, [dict(zip(columns, row)) for row in body]


def _as_number(value):
    try:
        text = str(value).strip().replace(",", ".")
        if text == "":
            return None
        return float(text)
    except Exception:
        return None


def csv_profile(req):
    columns, rows = _csv_dict_rows(req)
    if not rows:
        raise ValueError("CSV пуст")
    profile = []
    for column in columns:
        values = [row.get(column, "") for row in rows]
        texts = [str(value).strip() for value in values]
        nonempty = [value for value in texts if value != ""]
        numbers = [number for number in (_as_number(value) for value in nonempty) if number is not None]
        top = Counter(nonempty).most_common(3)
        item = {
            "column": column,
            "nulls": len(texts) - len(nonempty),
            "distinct": len(set(nonempty)),
            "sample_top": [[value, count] for value, count in top],
        }
        if numbers:
            numbers_sorted = sorted(numbers)
            item.update(
                type="number",
                min=numbers_sorted[0],
                max=numbers_sorted[-1],
                mean=sum(numbers) / len(numbers),
                median=numbers_sorted[len(numbers_sorted) // 2],
            )
        else:
            item["type"] = "text"
        profile.append(item)
    return _ok(rows=len(rows), columns=profile)


def csv_anomalies(req):
    columns, rows = _csv_dict_rows(req)
    if not rows:
        raise ValueError("CSV пуст")
    findings = []
    outlier_rows = {}
    for column in columns:
        pairs = []
        for index, row in enumerate(rows):
            number = _as_number(row.get(column, ""))
            if number is not None:
                pairs.append((index, number))
        if len(pairs) < 8:
            continue
        values = sorted(number for _, number in pairs)
        q1 = values[len(values) // 4]
        q3 = values[(len(values) * 3) // 4]
        iqr = q3 - q1
        if iqr <= 0:
            continue
        low = q1 - 1.5 * iqr
        high = q3 + 1.5 * iqr
        for index, number in pairs:
            if number < low or number > high:
                outlier_rows.setdefault(index, {})[column] = number
                findings.append(
                    {
                        "row": index + 2,
                        "column": column,
                        "value": number,
                        "expected_range": [round(low, 4), round(high, 4)],
                    }
                )
    result_rows = []
    for index, extra in sorted(outlier_rows.items())[:50]:
        row = dict(rows[index])
        row.update({"_row": index + 2})
        row.update(extra)
        result_rows.append(row)
    return _ok(findings=findings[:100], rows=result_rows, columns=columns + ["_row"])


def _svg_escape(value):
    return (
        str(value)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
    )


def csv_chart(req):
    columns, rows = _csv_dict_rows(req, limit=200)
    if not rows:
        raise ValueError("CSV пуст")
    x_column = str(req.get("x") or "").strip() or columns[0]
    y_column = str(req.get("y") or "").strip()
    if not y_column:
        for column in columns:
            if any(_as_number(row.get(column)) is not None for row in rows):
                y_column = column
                break
    if not y_column:
        raise ValueError("Не найдена числовая колонка для графика")
    points = []
    for row in rows[:60]:
        number = _as_number(row.get(y_column, ""))
        if number is None:
            continue
        points.append((str(row.get(x_column, "")), number))
    if not points:
        raise ValueError("Нет числовых значений для графика")
    output = str(req.get("output") or "").strip()
    if not output:
        raise ValueError("Укажите output для SVG")
    kind = str(req.get("chart_type") or req.get("type") or "bar").lower()
    width, height = 900, 420
    left, right, top, bottom = 70, 30, 40, 70
    max_value = max(value for _, value in points)
    min_value = min(0.0, min(value for _, value in points))
    span = (max_value - min_value) or 1.0
    plot_w = width - left - right
    plot_h = height - top - bottom

    def y_of(value):
        return top + plot_h - (value - min_value) / span * plot_h

    svg = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}">',
        '<rect width="100%" height="100%" fill="white"/>',
        f'<text x="{left}" y="24" font-family="sans-serif" font-size="18" fill="#222">'
        f'{_svg_escape(y_column)} by {_svg_escape(x_column)}</text>',
        f'<line x1="{left}" y1="{top + plot_h}" x2="{left + plot_w}" '
        f'y2="{top + plot_h}" stroke="#888"/>',
        f'<line x1="{left}" y1="{top}" x2="{left}" y2="{top + plot_h}" stroke="#888"/>',
    ]
    if kind == "line":
        coords = []
        for index, (_, value) in enumerate(points):
            x = left + (index + 0.5) / len(points) * plot_w
            coords.append(f"{x:.1f},{y_of(value):.1f}")
        svg.append(
            '<polyline fill="none" stroke="#1976d2" stroke-width="3" points="'
            + " ".join(coords) + '"/>'
        )
        for index, (_, value) in enumerate(points):
            x = left + (index + 0.5) / len(points) * plot_w
            svg.append(f'<circle cx="{x:.1f}" cy="{y_of(value):.1f}" r="3" fill="#1976d2"/>')
    else:
        bar_w = plot_w / max(1, len(points))
        for index, (_, value) in enumerate(points):
            x = left + index * bar_w + bar_w * 0.15
            y = y_of(max(0.0, value))
            h = abs(y_of(value) - y_of(0.0))
            svg.append(
                f'<rect x="{x:.1f}" y="{y:.1f}" width="{bar_w * 0.7:.1f}" '
                f'height="{h:.1f}" fill="#42a5f5"/>'
            )
    step = max(1, len(points) // 10)
    for index, (label, value) in enumerate(points):
        if index % step != 0:
            continue
        x = left + (index + 0.5) / len(points) * plot_w
        svg.append(
            f'<text x="{x:.1f}" y="{height - 40}" font-family="sans-serif" '
            f'font-size="11" text-anchor="middle" fill="#444">'
            f'{_svg_escape(label[:14])}</text>'
        )
        svg.append(
            f'<text x="{x:.1f}" y="{y_of(value) - 6:.1f}" font-family="sans-serif" '
            f'font-size="10" text-anchor="middle" fill="#333">{value:g}</text>'
        )
    svg.append("</svg>")
    with open(output, "w", encoding="utf-8") as handle:
        handle.write("\n".join(svg))
    return _ok(path=output, points=len(points), x=x_column, y=y_column, chart_type=kind)


def csv_write(req):
    path = req.get("path")
    rows = req.get("rows")
    if isinstance(rows, str):
        rows = json.loads(rows)
    if not path or not rows:
        raise ValueError("Нужны path и rows")
    delimiter = req.get("delimiter") or ","
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter=delimiter)
        for row in rows:
            if isinstance(row, dict):
                writer.writerow([_cell(value) for value in row.values()])
            elif isinstance(row, (list, tuple)):
                writer.writerow([_cell(value) for value in row])
            else:
                writer.writerow([_cell(row)])
    return _ok(path=path, size=os.path.getsize(path))


def _json_value(req):
    if "data" in req:
        value = req.get("data")
        if isinstance(value, str):
            try:
                return json.loads(value)
            except Exception:
                return value
        return value
    raw = req.get("json")
    if raw is None:
        raise ValueError("Нужны data или json")
    if isinstance(raw, str):
        return json.loads(raw)
    return raw


def json_read(req):
    _check_file(req.get("path"))
    with open(req.get("path"), "r", encoding="utf-8") as stream:
        value = json.load(stream)
    key = str(req.get("key") or "").strip()
    if key:
        for part in key.split("."):
            if isinstance(value, list):
                value = value[int(part)]
            elif isinstance(value, dict):
                value = value[part]
            else:
                raise ValueError("Ключ не найден: " + key)
    maximum = max(1000, min(int(req.get("max_chars") or MAX_TEXT), MAX_TEXT))
    rendered = json.dumps(value, ensure_ascii=False, indent=2, default=str)
    return _ok(
        value=rendered[:maximum],
        truncated=len(rendered) > maximum,
        type=type(value).__name__,
    )


def json_write(req):
    path = req.get("path")
    if not path:
        raise ValueError("Нужен path")
    value = _json_value(req)
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8") as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2, default=str)
    return _ok(path=path, size=os.path.getsize(path))


def _readonly_sqlite(path):
    _check_file(path)
    from urllib.parse import quote
    uri = "file:" + quote(os.path.abspath(path)) + "?mode=ro"
    return sqlite3.connect(uri, uri=True)


def _first_keyword(sql):
    lines = []
    for line in sql.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("--"):
            continue
        lines.append(stripped)
    if not lines:
        return ""
    return lines[0].split()[0].lower()


def sqlite_schema(req):
    connection = _readonly_sqlite(req.get("path"))
    try:
        cursor = connection.cursor()
        cursor.execute(
            "SELECT name FROM sqlite_master WHERE type IN ('table','view') "
            "AND name NOT LIKE 'sqlite_%' ORDER BY name LIMIT 50"
        )
        tables = []
        for (name,) in cursor.fetchall():
            cursor.execute("PRAGMA table_info(" + _quote_identifier(name) + ")")
            columns = [
                {"name": row[1], "type": row[2], "notnull": bool(row[3]), "pk": bool(row[5])}
                for row in cursor.fetchall()
            ]
            tables.append({"name": name, "columns": columns[:200]})
        return _ok(tables=tables, table_count=len(tables))
    finally:
        connection.close()


def sqlite_query(req):
    sql = str(req.get("sql") or "").strip()
    if not sql:
        raise ValueError("Укажите sql")
    first = _first_keyword(sql)
    if first not in ("select", "with", "pragma", "explain"):
        raise ValueError("Разрешены только SELECT/WITH/PRAGMA/EXPLAIN-запросы")
    connection = _readonly_sqlite(req.get("path"))
    try:
        cursor = connection.cursor()
        cursor.execute(sql, req.get("params") or [])
        columns = [item[0] for item in (cursor.description or [])]
        maximum = max(1, min(int(req.get("limit") or MAX_ROWS), MAX_ROWS))
        fetched = cursor.fetchmany(maximum + 1)
        truncated = len(fetched) > maximum
        fetched = fetched[:maximum]
        return _ok(
            columns=columns,
            rows=[[_cell(value) for value in row] for row in fetched],
            total_rows=len(fetched),
            truncated=truncated,
        )
    finally:
        connection.close()


def pdf_read(req):
    _check_file(req.get("path"))
    try:
        from PyPDF2 import PdfReader
    except Exception as exc:
        raise ValueError("PyPDF2 недоступен: " + str(exc))
    reader = PdfReader(req.get("path"))
    if getattr(reader, "is_encrypted", False):
        try:
            reader.decrypt("")
        except Exception:
            raise ValueError("PDF защищён паролем")
    selected = _parse_pages(req.get("pages"), len(reader.pages))
    maximum = max(1000, min(int(req.get("max_chars") or MAX_TEXT), MAX_TEXT))
    parts = []
    used = []
    total = 0
    truncated = False
    for index in selected:
        if total >= maximum:
            truncated = True
            break
        try:
            text = (reader.pages[index].extract_text() or "").strip()
        except Exception:
            text = ""
        if not text:
            continue
        block = "[стр. " + str(index + 1) + "]\n" + text
        remaining = maximum - total
        if len(block) > remaining:
            block = block[:remaining]
            truncated = True
        parts.append(block)
        used.append(index + 1)
        total += len(block)
    return _ok(
        text="\n\n".join(parts),
        pages=used,
        page_count=len(reader.pages),
        truncated=truncated,
    )


def _pdf_reader(path):
    try:
        from PyPDF2 import PdfReader
    except Exception as exc:
        raise ValueError("PyPDF2 недоступен: " + str(exc))
    _check_file(path)
    reader = PdfReader(path)
    if getattr(reader, "is_encrypted", False):
        try:
            reader.decrypt("")
        except Exception:
            raise ValueError("PDF защищён паролем")
    return reader


def _pdf_writer():
    try:
        from PyPDF2 import PdfWriter
    except Exception as exc:
        raise ValueError("PyPDF2 недоступен: " + str(exc))
    return PdfWriter()


def pdf_info(req):
    reader = _pdf_reader(req.get("path"))
    metadata = {}
    try:
        for key, value in (reader.metadata or {}).items():
            metadata[str(key)] = str(value)
    except Exception:
        metadata = {}
    pages = []
    for index, page in enumerate(reader.pages):
        try:
            text = page.extract_text() or ""
        except Exception:
            text = ""
        pages.append({"page": index + 1, "chars": len(text.strip())})
    return _ok(
        page_count=len(reader.pages),
        encrypted=bool(getattr(reader, "is_encrypted", False)),
        metadata=metadata,
        pages=pages,
    )


def pdf_merge(req):
    output = str(req.get("output") or "").strip()
    if not output:
        raise ValueError("Укажите output")
    raw_paths = req.get("paths") or []
    if isinstance(raw_paths, str):
        raw_paths = [item.strip() for item in raw_paths.split(";") if item.strip()]
    if not raw_paths:
        raise ValueError("Укажите paths — список PDF")
    writer = _pdf_writer()
    pages = 0
    try:
        for path in raw_paths:
            reader = _pdf_reader(str(path))
            for page in reader.pages:
                writer.add_page(page)
                pages += 1
        with open(output, "wb") as handle:
            writer.write(handle)
    finally:
        writer.close()
    return _ok(path=output, page_count=pages, size=os.path.getsize(output))


def pdf_extract_pages(req):
    reader = _pdf_reader(req.get("path"))
    output = str(req.get("output") or "").strip()
    if not output:
        raise ValueError("Укажите output")
    selected = _parse_pages(req.get("pages"), len(reader.pages))
    if not selected:
        raise ValueError("Не выбрано ни одной страницы")
    writer = _pdf_writer()
    try:
        for index in selected:
            writer.add_page(reader.pages[index])
        with open(output, "wb") as handle:
            writer.write(handle)
    finally:
        writer.close()
    return _ok(path=output, pages=[index + 1 for index in selected], size=os.path.getsize(output))


def pdf_split(req):
    reader = _pdf_reader(req.get("path"))
    output_dir = str(req.get("output") or "").strip()
    if not output_dir:
        raise ValueError("Укажите output — папку для страниц")
    os.makedirs(output_dir, exist_ok=True)
    selected = _parse_pages(req.get("pages"), len(reader.pages))
    if not selected:
        raise ValueError("Не выбрано ни одной страницы")
    stem = os.path.splitext(os.path.basename(str(req.get("path"))))[0]
    files = []
    for index in selected:
        writer = _pdf_writer()
        try:
            writer.add_page(reader.pages[index])
            target = os.path.join(output_dir, f"{stem}-p{index + 1}.pdf")
            with open(target, "wb") as handle:
                writer.write(handle)
            files.append(target)
        finally:
            writer.close()
    return _ok(path=output_dir, files=files, pages=[index + 1 for index in selected])


def pdf_rotate(req):
    reader = _pdf_reader(req.get("path"))
    output = str(req.get("output") or "").strip()
    if not output:
        raise ValueError("Укажите output")
    try:
        degrees = int(req.get("degrees") or 90)
    except Exception:
        raise ValueError("degrees должен быть числом")
    if degrees % 90 != 0 or degrees == 0:
        raise ValueError("degrees должен быть кратен 90")
    selected = set(_parse_pages(req.get("pages"), len(reader.pages)))
    writer = _pdf_writer()
    try:
        for index, page in enumerate(reader.pages):
            if index in selected:
                page.rotate(degrees)
            writer.add_page(page)
        with open(output, "wb") as handle:
            writer.write(handle)
    finally:
        writer.close()
    return _ok(path=output, pages=[index + 1 for index in sorted(selected)], size=os.path.getsize(output))


def _parse_pages(raw, count):
    if not raw:
        return list(range(min(count, 50)))
    pages = []
    for part in str(raw).split(","):
        token = part.strip()
        if not token:
            continue
        if "-" in token:
            start, end = token.split("-", 1)
            first = max(1, int(start))
            last = min(count, int(end))
            pages.extend(range(first - 1, last))
        else:
            number = int(token)
            if 1 <= number <= count:
                pages.append(number - 1)
    unique = []
    for index in pages:
        if index not in unique:
            unique.append(index)
    return unique[:100]


def xlsx_read(req):
    _check_file(req.get("path"))
    try:
        from openpyxl import load_workbook
    except Exception as exc:
        raise ValueError("openpyxl недоступен: " + str(exc))
    workbook = load_workbook(
        req.get("path"),
        read_only=True,
        data_only=True,
    )
    try:
        names = list(workbook.sheetnames)
        requested = str(req.get("sheet") or "").strip()
        sheet = workbook[requested] if requested else workbook[workbook.sheetnames[0]]
        maximum = max(1, min(int(req.get("max_rows") or MAX_ROWS), MAX_ROWS))
        rows = []
        for index, row in enumerate(sheet.iter_rows(values_only=True)):
            if index > maximum:
                break
            rows.append([_cell(value) for value in row])
        truncated = len(rows) > maximum
        rows = rows[:maximum]
        if not rows:
            return _ok(sheet=sheet.title, sheets=names, columns=[], rows=[], truncated=False)
        columns = [str(value).strip() or ("col" + str(i + 1)) for i, value in enumerate(rows[0])]
        return _ok(
            sheet=sheet.title,
            sheets=names,
            columns=columns,
            rows=rows[1:],
            total_rows=max(0, len(rows) - 1),
            truncated=truncated,
        )
    finally:
        workbook.close()


_COMMANDS = {
    "csv_info": csv_info,
    "csv_read": csv_read,
    "csv_query": csv_query,
    "csv_profile": csv_profile,
    "csv_anomalies": csv_anomalies,
    "csv_chart": csv_chart,
    "csv_write": csv_write,
    "json_read": json_read,
    "json_write": json_write,
    "sqlite_schema": sqlite_schema,
    "sqlite_query": sqlite_query,
    "pdf_read": pdf_read,
    "pdf_info": pdf_info,
    "pdf_merge": pdf_merge,
    "pdf_extract_pages": pdf_extract_pages,
    "pdf_split": pdf_split,
    "pdf_rotate": pdf_rotate,
    "xlsx_read": xlsx_read,
}


def run_command(raw):
    try:
        request = json.loads(raw) if isinstance(raw, str) else dict(raw)
        command = str(request.get("command") or "").strip()
        handler = _COMMANDS.get(command)
        if handler is None:
            return _error("Неизвестная команда: " + command)
        return handler(request)
    except Exception as exc:
        return _error(type(exc).__name__ + ": " + str(exc))
