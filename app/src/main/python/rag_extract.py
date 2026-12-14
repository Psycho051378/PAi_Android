"""Извлечение текста из документов для локального RAG.

Вызывается из Kotlin:
    Python.getInstance().getModule("rag_extract").callAttr("extract", path, max_chars)

Возвращает JSON-строку:
    {"status":"ok","format":"pdf","text":"...","pages":[1,2],"truncated":false}
    {"status":"error","error":"..."}

Модуль намеренно не ходит в сеть и не исполняет пользовательский код.
"""

import json
import os


TEXT_EXTENSIONS = {
    ".txt", ".md", ".markdown", ".csv", ".json", ".xml",
    ".log", ".yml", ".yaml", ".html", ".htm",
}


def extract(path, max_chars=250000):
    try:
        maximum = max(1000, min(int(max_chars), 1000000))
        extension = os.path.splitext(path)[1].lower()
        if extension == ".pdf":
            return _extract_pdf(path, maximum)
        if extension == ".docx":
            return _extract_docx(path, maximum)
        if extension in (".xlsx", ".xlsm"):
            return _extract_xlsx(path, maximum)
        if extension in TEXT_EXTENSIONS:
            return _extract_text(path, maximum)
        return _error("Формат не поддерживается: " + (extension or "без расширения"))
    except Exception as exc:
        return _error(type(exc).__name__ + ": " + str(exc))


def _ok(text, fmt, truncated=False, pages=None):
    text = (text or "").strip()
    if not text:
        return _error("В документе не найден текст (возможно, это скан или пустой файл)")
    return {
        "status": "ok",
        "format": fmt,
        "text": text,
        "truncated": bool(truncated),
        "pages": pages or [],
    }


def _error(message):
    return {"status": "error", "error": str(message)}


def _extract_pdf(path, maximum):
    try:
        from PyPDF2 import PdfReader
    except Exception as exc:
        return _error("PyPDF2 недоступен: " + str(exc))

    reader = PdfReader(path)
    if getattr(reader, "is_encrypted", False):
        try:
            reader.decrypt("")
        except Exception:
            return _error("PDF защищён паролем — индексация невозможна")

    parts = []
    pages = []
    total = 0
    truncated = False
    for index, page in enumerate(reader.pages):
        if total >= maximum:
            truncated = True
            break
        try:
            page_text = (page.extract_text() or "").strip()
        except Exception:
            page_text = ""
        if not page_text:
            continue
        block = "[стр. " + str(index + 1) + "]\n" + page_text
        remaining = maximum - total
        if len(block) > remaining:
            block = block[:remaining]
            truncated = True
        parts.append(block)
        pages.append(index + 1)
        total += len(block)
    return _ok("\n\n".join(parts), "pdf", truncated, pages)


def _extract_docx(path, maximum):
    try:
        from docx import Document
    except Exception as exc:
        return _error("python-docx недоступен: " + str(exc))

    document = Document(path)
    parts = []
    total = 0
    truncated = False

    def add(value):
        nonlocal total, truncated
        text = (value or "").strip()
        if not text:
            return
        if total + len(text) + 1 > maximum:
            text = text[:max(0, maximum - total)]
            truncated = True
        if text:
            parts.append(text)
            total += len(text) + 1

    for paragraph in document.paragraphs:
        add(paragraph.text)

    for table in document.tables:
        for row in table.rows:
            cells = []
            for cell in row.cells:
                cell_text = (cell.text or "").strip()
                if cell_text:
                    cells.append(cell_text)
            if cells:
                add(" | ".join(cells))

    return _ok("\n".join(parts), "docx", truncated)


def _extract_xlsx(path, maximum):
    try:
        from openpyxl import load_workbook
    except Exception as exc:
        return _error("openpyxl недоступен: " + str(exc))

    workbook = load_workbook(path, read_only=True, data_only=True)
    parts = []
    total = 0
    truncated = False
    try:
        for sheet in workbook.worksheets:
            header = "[лист: " + str(sheet.title) + "]"
            if total + len(header) + 1 > maximum:
                truncated = True
                break
            parts.append(header)
            total += len(header) + 1
            for row in sheet.iter_rows(values_only=True):
                cells = []
                for value in row:
                    if value is None:
                        continue
                    text = str(value).strip()
                    if text:
                        cells.append(text)
                if not cells:
                    continue
                line = " | ".join(cells)
                if total + len(line) + 1 > maximum:
                    truncated = True
                    break
                parts.append(line)
                total += len(line) + 1
            if truncated:
                break
    finally:
        workbook.close()
    return _ok("\n".join(parts), "xlsx", truncated)


def _extract_text(path, maximum):
    text = _read_text(path)
    truncated = len(text) > maximum
    return _ok(text[:maximum], os.path.splitext(path)[1].lstrip("."), truncated)


def _read_text(path):
    for encoding in ("utf-8-sig", "utf-8", "cp1251"):
        try:
            with open(path, "r", encoding=encoding) as handle:
                return handle.read()
        except UnicodeDecodeError:
            continue
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        return handle.read()
