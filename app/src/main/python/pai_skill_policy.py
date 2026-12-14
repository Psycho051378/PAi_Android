"""Статическая политика для самосозданных Python-навыков.

Модуль ничего не исполняет: он разбирает код через ast и возвращает список
нарушений. Это не песочница, а предохранитель перед ревью пользователем.
"""

import ast
import json

ALWAYS_BLOCKED_MODULES = {
    "subprocess", "ctypes", "pty", "multiprocessing", "pickle", "marshal",
    "shutil", "importlib", "runpy", "code", "codeop", "zipimport",
    "socket", "ssl", "ftplib", "smtplib", "telnetlib", "websocket",
    "websockets", "xmlrpc",
}

NETWORK_MODULES = {"requests", "httpx", "urllib", "urllib3", "http", "aiohttp"}

HARD_DANGEROUS_ATTRS = {
    "system", "popen", "remove", "unlink", "rmdir", "removedirs", "chmod",
    "chown", "kill", "fork", "forkpty", "execv", "execve", "execvp",
    "execvpe", "spawnl", "spawnle", "spawnlp", "spawnlpe", "spawnv",
    "spawnve", "spawnvp", "spawnvpe", "abort",
}

PATH_MUTATION_ATTRS = {"replace", "rename"}
FILE_WRITE_ATTRS = {"write_text", "write_bytes", "mkdir", "makedirs", "touch"}
EXEC_NAMES = {"eval", "exec", "compile", "__import__", "vars"}
PRIVATE_ATTRS = {
    "__globals__", "__subclasses__", "__code__", "__builtins__",
    "__import__", "__loader__", "__spec__", "__dict__", "gi_frame", "cr_frame",
}


def audit(code, allow_network=False, allow_file_write=False):
    findings = []
    try:
        tree = ast.parse(code)
    except SyntaxError as exc:
        return json.dumps({"ok": False, "findings": ["syntax: %s" % exc]})

    aliases = {}
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                root = alias.name.split(".")[0]
                aliases[alias.asname or root] = alias.name
                _check_module(root, alias.name, node.lineno, findings, allow_network)
        elif isinstance(node, ast.ImportFrom):
            module = node.module or ""
            root = module.split(".")[0]
            _check_module(root, module, node.lineno, findings, allow_network)
            for alias in node.names:
                if alias.name == "*":
                    findings.append("line %d: star import from %s" % (node.lineno, module))
                    continue
                full = (module + "." if module else "") + alias.name
                aliases[alias.asname or alias.name] = full

    for node in ast.walk(tree):
        if isinstance(node, ast.Name):
            if node.id in EXEC_NAMES:
                findings.append("line %d: запрещённый вызов %s" % (node.lineno, node.id))
            elif node.id == "__builtins__":
                findings.append("line %d: доступ к __builtins__" % node.lineno)
        elif isinstance(node, ast.Attribute):
            if node.attr in PRIVATE_ATTRS:
                findings.append("line %d: опасный атрибут %s" % (node.lineno, node.attr))
        elif isinstance(node, ast.Call):
            _check_call(node, aliases, allow_network, allow_file_write, findings)
        elif isinstance(node, ast.Subscript):
            key = node.slice
            if isinstance(key, ast.Constant) and isinstance(key.value, str):
                if (key.value in PRIVATE_ATTRS or key.value in EXEC_NAMES or
                        key.value in HARD_DANGEROUS_ATTRS):
                    findings.append(
                        "line %d: доступ к опасному имени %s через []" % (node.lineno, key.value)
                    )

    unique = []
    seen = set()
    for item in findings:
        if item not in seen:
            seen.add(item)
            unique.append(item)
    return json.dumps({"ok": not unique, "findings": unique})


def _check_module(root, full, lineno, findings, allow_network):
    if root in ALWAYS_BLOCKED_MODULES:
        findings.append("line %d: запрещённый модуль %s" % (lineno, full))
    elif root in NETWORK_MODULES and not allow_network:
        findings.append(
            "line %d: сеть запрещена без capability network (%s)" % (lineno, full)
        )


def _expr_name(node):
    if isinstance(node, ast.Name):
        return node.id
    if isinstance(node, ast.Attribute):
        base = _expr_name(node.value)
        return (base + "." if base else "") + node.attr
    if isinstance(node, ast.Call):
        return _expr_name(node.func)
    if isinstance(node, ast.Subscript):
        return _expr_name(node.value)
    return None


def _resolve(name, aliases):
    if not name:
        return name
    parts = name.split(".")
    if parts[0] in aliases:
        parts[0] = aliases[parts[0]]
    return ".".join(parts)


def _check_call(node, aliases, allow_network, allow_file_write, findings):
    func = node.func
    raw_name = _expr_name(func)
    name = _resolve(raw_name, aliases) or ""
    attr = func.attr if isinstance(func, ast.Attribute) else ""
    short = name.split(".")[-1] if name else attr
    line = node.lineno

    is_builtin_name = isinstance(func, ast.Name)
    if short in EXEC_NAMES and (
        is_builtin_name or name.startswith("builtins.") or name == short
    ):
        findings.append("line %d: запрещённый вызов %s" % (line, short))

    # globals()/locals() сами по себе не запрещены: модель часто читает так
    # query. Опасные имена внутри них ловятся отдельно ([] и .get ниже).
    if raw_name in {"globals.get", "locals.get"} and node.args:
        key = node.args[0]
        if isinstance(key, ast.Constant) and isinstance(key.value, str):
            if (key.value in PRIVATE_ATTRS or key.value in EXEC_NAMES or
                    key.value in HARD_DANGEROUS_ATTRS):
                findings.append(
                    "line %d: доступ к опасному имени %s через globals" % (line, key.value)
                )

    if short == "getattr" and len(node.args) >= 2:
        attribute = node.args[1]
        if isinstance(attribute, ast.Constant) and isinstance(attribute.value, str):
            if (attribute.value in HARD_DANGEROUS_ATTRS or
                    attribute.value in EXEC_NAMES or
                    attribute.value in PRIVATE_ATTRS):
                findings.append(
                    "line %d: getattr с опасным атрибутом %s" % (line, attribute.value)
                )
        else:
            findings.append("line %d: динамический getattr запрещён" % line)

    if short == "open" or name in {"open", "builtins.open", "io.open"} or attr == "open":
        mode = "r"
        dynamic = False
        if len(node.args) >= 2:
            mode, dynamic = _open_mode(node.args[1])
        for keyword in node.keywords:
            if keyword.arg == "mode":
                mode, dynamic = _open_mode(keyword.value)
        if dynamic and not allow_file_write:
            findings.append("line %d: динамический режим open без capability files" % line)
        elif any(ch in mode for ch in "wax+") and not allow_file_write:
            findings.append(
                "line %d: запись через open без capability files (mode=%s)" % (line, mode)
            )

    if attr in HARD_DANGEROUS_ATTRS:
        findings.append("line %d: опасный вызов %s" % (line, attr))
    elif short in HARD_DANGEROUS_ATTRS and (
        is_builtin_name or name.startswith("os.") or name.startswith("posix.")
        or name.startswith("nt.")
    ):
        findings.append("line %d: опасный вызов %s" % (line, short))

    if attr in PATH_MUTATION_ATTRS:
        base = _resolve(_expr_name(func.value), aliases) or ""
        if base in {"os", "posix", "nt"} or base.endswith("Path") or base.startswith("pathlib"):
            findings.append("line %d: перемещение/перезапись файла %s" % (line, attr))

    if attr in FILE_WRITE_ATTRS and not allow_file_write:
        findings.append(
            "line %d: запись в файл %s без capability files" % (line, attr)
        )


def _open_mode(node):
    if isinstance(node, ast.Constant) and isinstance(node.value, str):
        return node.value, False
    return "r", True
