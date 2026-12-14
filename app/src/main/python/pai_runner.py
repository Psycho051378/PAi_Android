"""Доверенный запуск Python-кода с дедлайном.

Chaquopy исполняет Python в процессе приложения, поэтому настоящего
kill(2) нет. Watchdog поднимает асинхронное исключение в исполняющем потоке
(ctypes), а если pythonapi недоступен — включает построчный trace с проверкой
времени. Это останавливает пользовательские циклы; C-расширение, зависшее
внутри вызова, прервать нельзя.

Модуль не даёт песочницы: статическая политика проверяется до запуска.
"""

import sys
import threading
import time

try:
    import ctypes
except Exception:
    ctypes = None


class DeadlineExceeded(BaseException):
    """Намеренно BaseException: обычный except Exception его не глотает."""


def _async_api_available():
    if ctypes is None:
        return False
    try:
        return hasattr(ctypes, "pythonapi") and hasattr(
            ctypes.pythonapi, "PyThreadState_SetAsyncExc"
        )
    except Exception:
        return False


def _install_async_watchdog(deadline):
    thread_id = threading.get_ident()
    state = {"done": False}

    def fire():
        if state["done"]:
            return
        try:
            ctypes.pythonapi.PyThreadState_SetAsyncExc(
                ctypes.c_ulong(thread_id),
                ctypes.py_object(DeadlineExceeded),
            )
        except Exception:
            pass

    timer = threading.Timer(max(0.05, deadline - time.monotonic()), fire)
    timer.daemon = True
    timer.start()
    state["timer"] = timer
    return state


_trace_state = threading.local()


def _trace(frame, event, arg):
    deadline = getattr(_trace_state, "deadline", None)
    if deadline is not None and time.monotonic() > deadline:
        raise DeadlineExceeded("Python execution deadline exceeded")
    return _trace


def exec_with_deadline(code, scope, timeout_seconds=20):
    """exec(code) с дедлайном; бросает DeadlineExceeded."""
    try:
        seconds = max(0.5, float(timeout_seconds))
    except Exception:
        seconds = 20.0
    deadline = time.monotonic() + seconds
    compiled = compile(code, "<pai-skill>", "exec")
    if _async_api_available():
        state = _install_async_watchdog(deadline)
        try:
            exec(compiled, scope, scope)
        finally:
            state["done"] = True
            try:
                state["timer"].cancel()
            except Exception:
                pass
        if time.monotonic() > deadline:
            raise DeadlineExceeded("Python execution deadline exceeded")
        return True

    _trace_state.deadline = deadline
    previous = sys.gettrace()
    sys.settrace(_trace)
    try:
        exec(compiled, scope, scope)
    finally:
        sys.settrace(previous)
        _trace_state.deadline = None
    if time.monotonic() > deadline:
        raise DeadlineExceeded("Python execution deadline exceeded")
    return True


def run_main(code, scope, timeout_seconds=20):
    """Удобная обёртка для вызовов из Kotlin."""
    return exec_with_deadline(code, scope, timeout_seconds)
