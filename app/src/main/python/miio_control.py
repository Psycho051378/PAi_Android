"""
miio_control.py — управление устройствами Xiaomi MiIO/MIoT через UDP напрямую.

Чистая реализация протокола без сетевых запросов к облаку Xiaomi.
Использует pycryptodome (Crypto.Cipher.AES) для шифрования.
ВАЖНО: Заголовки пакетов MiIO ВСЕГДА используют Big-Endian (>).

Поддерживаются два диалекта:
- legacy miIO: get_prop / set_power / app_start (пылесосы и старые устройства);
- MIoT: get_properties / set_properties (новые устройства, например
  zhimi.humidifier.ca7 — Smartmi Evaporative Humidifier 3 Lite).
"""

import json
import socket
import hashlib
import struct
import sys

try:
    from Crypto.Cipher import AES
except ImportError:
    print("[-] Ошибка: Библиотека pycryptodome не установлена.")
    sys.exit(1)


PORT = 54321
DISCOVER_TIMEOUT = 2.0
RESPONSE_TIMEOUT = 4.0

# Свойства увлажнителя Smartmi (ca6/ca7-совместимая схема MIoT).
HUMIDIFIER_PROPERTIES = [
    (2, 1),   # power
    (2, 2),   # fault
    (2, 3),   # mode: 2 sleep, 3 auto, 4 favorite
    (2, 5),   # target humidity 30..60
    (2, 6),   # water level
    (2, 9),   # automatic air drying
    (2, 11),  # status: 1 off, 2 humidifying, 3 air drying, 4 self-cleaning
    (3, 1),   # relative humidity
    (3, 2),   # temperature
    (6, 2),   # screen brightness
    (7, 1),   # alarm/buzzer
    (8, 1),   # physical controls locked
    (10, 1),  # actual speed
]

MODE_NAMES = {2: "sleep", 3: "auto", 4: "favorite"}
STATUS_NAMES = {1: "off", 2: "humidifying", 3: "air_drying", 4: "self_cleaning"}


def control(ip, token, command, params='{}', device_type=''):
    """
    Выполнить команду управления на устройстве MiIO/MIoT.

    :param ip: IP устройства
    :param token: 32-символьный hex-токен
    :param command: turn_on / turn_off / status / set_mode / set_humidity ...
    :param params: JSON-строка с параметрами команды
    :param device_type: HUMIDIFIER / VACUUM / LIGHT / OTHER (подсказка профиля)
    """
    try:
        p = json.loads(params) if params and params != '{}' else {}
        if not isinstance(p, dict):
            p = {}

        profile = _normalize_profile(
            device_type or p.get('deviceType') or p.get('device_type') or ''
        )
        if profile == 'humidifier':
            return _humidifier_control(ip, token, command, p)
        return _legacy_control(ip, token, command, p, profile)
    except ValueError as e:
        return _json_error(str(e))
    except Exception as e:
        return _json_error(f"MiIO: {e}")


# ═══════════════════ Профили ═══════════════════

def _normalize_profile(value):
    text = str(value or '').strip().lower()
    if 'humid' in text:
        return 'humidifier'
    if 'vacuum' in text or 'roborock' in text or 'dreame' in text:
        return 'vacuum'
    return 'generic'


def _int(value, default=0):
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _clamp(value, low, high):
    return max(low, min(high, value))


# ═══════════════════ Legacy miIO ═══════════════════

def _legacy_control(ip, token, command, p, profile):
    if command in ('turn_on', 'power_on', 'start'):
        if profile == 'vacuum':
            resp = _miio_request(ip, token, 'app_start', [])
        else:
            resp = _miio_request(ip, token, 'set_power', ['on'])
            # Новые MIoT-устройства могут не знать legacy set_power.
            if not resp.get('ok') and _looks_unsupported(resp.get('error', '')):
                resp = _miot_set_request(ip, token, 2, 1, True)
        return _action_response(resp, 'включено')

    if command in ('turn_off', 'power_off', 'stop'):
        if profile == 'vacuum':
            resp = _miio_request(ip, token, 'app_stop', [])
        else:
            resp = _miio_request(ip, token, 'set_power', ['off'])
            if not resp.get('ok') and _looks_unsupported(resp.get('error', '')):
                resp = _miot_set_request(ip, token, 2, 1, False)
        return _action_response(resp, 'выключено')

    if command == 'charge':
        if profile != 'vacuum':
            return _json_error('Зарядная база поддерживается только пылесосами')
        return _action_response(
            _miio_request(ip, token, 'app_charge', []),
            'отправлен на зарядку'
        )

    if command == 'status':
        return _legacy_status(ip, token, p)

    if command == 'set_brightness':
        level = _clamp(_int(p.get('level', p.get('value', 50)), 50), 1, 100)
        return _action_response(
            _miio_request(ip, token, 'set_brightness', [level]),
            'яркость изменена'
        )

    if command in ('set_fan_speed', 'fan_speed'):
        if profile == 'vacuum':
            speed = str(p.get('speed', p.get('mode', 'balanced'))).lower()
            levels = {
                'quiet': 101, 'silent': 101, 'тихий': 101,
                'balanced': 102, 'standard': 102, 'средний': 102,
                'turbo': 103, 'max': 104, 'maximum': 104, 'турбо': 104,
            }
            level = levels.get(speed)
            if level is None:
                return _json_error('Скорости: quiet, balanced, turbo, max')
            return _action_response(
                _miio_request(ip, token, 'set_custom_mode', [level]),
                'скорость изменена'
            )
        return _json_error('Скорость вентилятора не поддерживается этим устройством')

    if command == 'set_mode':
        return _json_error(
            'Режимы уборки задаются отдельными командами пылесоса'
            if profile == 'vacuum'
            else 'Смена режима не поддерживается этим устройством'
        )

    if command == 'custom':
        method = p.get('method', 'get_prop')
        args = p.get('args', [])
        return _miio_send(ip, token, method, args)

    return _json_error(f'Неизвестная команда: {command}')


def _legacy_status(ip, token, p):
    props = p.get('props')
    if not isinstance(props, list) or not props:
        props = ['state', 'battery', 'clean_time', 'fan_power', 'area', 'main_brush_life']

    resp = _miio_request(ip, token, 'get_prop', props)
    if resp.get('ok'):
        return _json_ok(resp.get('result'))

    # Устройство может быть MIoT-only: пробуем прочитать хотя бы питание.
    miot = _miot_get_request(ip, token, [(2, 1)])
    if miot.get('ok'):
        value = miot['values'].get((2, 1))
        return _json_ok({'power': bool(value) if value is not None else None})
    return _json_error(resp.get('error', 'Устройство не ответило'))


# ═══════════════════ MIoT (увлажнитель) ═══════════════════

def _humidifier_control(ip, token, command, p):
    if command in ('turn_on', 'power_on', 'start'):
        return _action_response(
            _miot_set_request(ip, token, 2, 1, True),
            'увлажнитель включён'
        )

    if command in ('turn_off', 'power_off', 'stop'):
        return _action_response(
            _miot_set_request(ip, token, 2, 1, False),
            'увлажнитель выключен'
        )

    if command == 'status':
        return _humidifier_status(ip, token)

    if command in ('set_mode', 'mode'):
        mode = _mode_code(p.get('mode', p.get('value', 'auto')))
        if mode is None:
            return _json_error('Поддерживаемые режимы: auto, sleep, favorite')
        return _action_response(
            _miot_set_request(ip, token, 2, 3, mode),
            'режим изменён'
        )

    if command in ('set_humidity', 'set_target_humidity', 'set_target_humidity_level'):
        level = _clamp(
            _int(p.get('level', p.get('humidity', p.get('value', 50))), 50),
            30, 60
        )
        return _action_response(
            _miot_set_request(ip, token, 2, 5, level),
            f'целевая влажность {level}%'
        )

    if command == 'set_brightness':
        # У ca7 яркость экрана дискретная: 0 off, 1 dim, 2 normal.
        level = _screen_level(p.get('level', p.get('value', 2)))
        return _action_response(
            _miot_set_request(ip, token, 6, 2, level),
            'яркость экрана изменена'
        )

    if command == 'charge':
        return _json_error('У увлажнителя нет зарядной базы')

    if command == 'custom':
        method = p.get('method', 'get_properties')
        args = p.get('args', [])
        return _miio_send(ip, token, method, args)

    return _json_error(f'Неизвестная команда: {command}')


def _humidifier_status(ip, token):
    resp = _miot_get_request(ip, token, HUMIDIFIER_PROPERTIES)
    if not resp.get('ok'):
        return _json_error(resp.get('error', 'Устройство не ответило'))

    values = resp['values']
    result = {}

    power = values.get((2, 1))
    if power is not None:
        result['power'] = bool(power)

    fault = values.get((2, 2))
    if fault:
        result['fault'] = fault

    mode_code = values.get((2, 3))
    if mode_code is not None:
        result['mode'] = MODE_NAMES.get(mode_code, str(mode_code))
        result['mode_code'] = mode_code

    target = values.get((2, 5))
    if target is not None:
        result['target_humidity'] = target

    water = values.get((2, 6))
    if water is not None:
        result['water_level'] = water

    drying = values.get((2, 9))
    if drying is not None:
        result['automatic_air_drying'] = bool(drying)

    status_code = values.get((2, 11))
    if status_code is not None:
        result['status'] = STATUS_NAMES.get(status_code, str(status_code))
        result['status_code'] = status_code

    humidity = values.get((3, 1))
    if humidity is not None:
        result['humidity'] = humidity

    temperature = values.get((3, 2))
    if temperature is not None:
        result['temperature'] = temperature

    brightness = values.get((6, 2))
    if brightness is not None:
        result['screen_brightness'] = brightness

    alarm = values.get((7, 1))
    if alarm is not None:
        result['alarm'] = bool(alarm)

    child_lock = values.get((8, 1))
    if child_lock is not None:
        result['child_lock'] = bool(child_lock)

    speed = values.get((10, 1))
    if speed is not None:
        result['actual_speed'] = speed

    return _json_ok(result)


def _mode_code(value):
    if isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        return int(value)
    text = str(value or '').strip().lower()
    if text in ('2', 'sleep', 'night', 'ночь', 'тихий', 'silent', 'low'):
        return 2
    if text in ('3', 'auto', 'авто', 'автоматический'):
        return 3
    if text in ('4', 'favorite', 'fav', 'избранное', 'комфорт', 'manual', 'high', 'max'):
        return 4
    return None


def _screen_level(value):
    if isinstance(value, bool):
        return 2 if value else 0
    if isinstance(value, (int, float)):
        number = int(value)
        if number <= 0:
            return 0
        if number <= 50:
            return 1
        return 2
    text = str(value or '').strip().lower()
    return {'off': 0, 'dark': 0, 'dim': 1, 'glimmer': 1, 'normal': 2, 'bright': 2}.get(text, 2)


# ═══════════════════ MIoT helpers ═══════════════════

def _miot_get_request(ip, token, properties):
    payload = [
        {'did': f'{siid}-{piid}', 'siid': siid, 'piid': piid}
        for siid, piid in properties
    ]
    resp = _miio_request(ip, token, 'get_properties', payload)
    if not resp.get('ok'):
        return resp

    result = resp.get('result')
    if not isinstance(result, list):
        return {'ok': False, 'error': 'Неожиданный ответ get_properties'}

    values = {}
    errors = []
    for item in result:
        if not isinstance(item, dict):
            continue
        code = item.get('code', 0)
        if code not in (0, None):
            errors.append(code)
            continue
        key = (item.get('siid'), item.get('piid'))
        if 'value' in item:
            values[key] = item['value']

    if not values:
        if errors:
            return {
                'ok': False,
                'error': f'Устройство отклонило чтение свойств (код {errors[0]})'
            }
        return {'ok': False, 'error': 'Устройство не вернуло значения свойств'}

    return {'ok': True, 'values': values}


def _miot_set_request(ip, token, siid, piid, value):
    payload = [{
        'did': f'{siid}-{piid}',
        'siid': siid,
        'piid': piid,
        'value': value,
    }]
    resp = _miio_request(ip, token, 'set_properties', payload)
    if not resp.get('ok'):
        return resp

    result = resp.get('result')
    if isinstance(result, list):
        for item in result:
            if isinstance(item, dict) and item.get('code') not in (0, None):
                return {
                    'ok': False,
                    'error': f'Устройство отклонило команду (код {item.get("code")})'
                }
    return {'ok': True, 'result': value}


# ═══════════════════ Транспорт MiIO ═══════════════════

def _miio_discover(ip, timeout=DISCOVER_TIMEOUT):
    """
    Отправляет классический незашифрованный Hello-пакет MiIO (handshake).
    Возвращает (device_id, stamp) или None.
    """
    packet = b'\x21\x31\x00\x20' + b'\xff' * 28

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    try:
        # Дублируем hello: UDP не гарантирует доставку.
        sock.sendto(packet, (ip, PORT))
        sock.sendto(packet, (ip, PORT))
        resp_data, _addr = sock.recvfrom(1024)
    except socket.timeout:
        return None
    except OSError:
        return None
    finally:
        sock.close()

    if len(resp_data) < 32 or resp_data[:2] != b'\x21\x31':
        return None

    device_id = int.from_bytes(resp_data[8:12], byteorder='big')
    stamp = int.from_bytes(resp_data[12:16], byteorder='big')

    if device_id == 0:
        return None

    return device_id, stamp


def _miio_request(ip, token_hex, method, params, timeout=RESPONSE_TIMEOUT):
    """
    Отправляет зашифрованную команду и возвращает словарь:
    {'ok': True, 'result': ...} либо {'ok': False, 'error': '...'}.
    """
    try:
        token = _parse_token(token_hex)
        key = hashlib.md5(token).digest()
        iv = hashlib.md5(key + token).digest()

        discovered = _miio_discover(ip)
        if discovered is None:
            return {
                'ok': False,
                'error': f'Discovery timeout: {ip}:{PORT} не отвечает '
                         f'(проверь IP и что устройство в той же сети)'
            }

        device_id, stamp = discovered
        stamp += 1

        payload_json = json.dumps(
            {'id': 1, 'method': method, 'params': params},
            separators=(',', ':'),
            ensure_ascii=False,
        )
        # Нулевой байт перед padding — так делает python-miio.
        payload_bytes = payload_json.encode('utf-8') + b'\x00'

        pad_len = 16 - (len(payload_bytes) % 16)
        payload_padded = payload_bytes + bytes([pad_len]) * pad_len

        cipher = AES.new(key, AES.MODE_CBC, iv)
        encrypted = cipher.encrypt(payload_padded)

        total_len = 32 + len(encrypted)
        hdr = struct.pack('>HHIII', 0x2131, total_len, 0x0000, device_id, stamp)

        checksum = hashlib.md5(hdr + token + encrypted).digest()
        packet = hdr + checksum + encrypted

        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.settimeout(timeout)
        try:
            sock.sendto(packet, (ip, PORT))
            resp_data, _addr = sock.recvfrom(4096)
        except socket.timeout:
            return {
                'ok': False,
                'error': f'Таймаут {int(timeout)}с: устройство не ответило. '
                         f'Проверь токен (32 hex) и IP {ip}'
            }
        except OSError as e:
            return {'ok': False, 'error': f'Сетевая ошибка: {e}'}
        finally:
            sock.close()

        if len(resp_data) < 32:
            return {'ok': False, 'error': 'Короткий ответ устройства'}

        enc_resp = resp_data[32:]
        if not enc_resp:
            return {'ok': False, 'error': 'Пустой ответ устройства'}

        enc_resp = enc_resp[:len(enc_resp) - (len(enc_resp) % 16)]
        if not enc_resp:
            return {'ok': False, 'error': 'Некорректный размер ответа устройства'}

        cipher2 = AES.new(key, AES.MODE_CBC, iv)
        decrypted = cipher2.decrypt(enc_resp)

        if decrypted:
            pad_val = decrypted[-1]
            if 0 < pad_val <= 16:
                decrypted = decrypted[:-pad_val]
        decrypted = decrypted.rstrip(b'\x00')

        try:
            resp_json = json.loads(decrypted.decode('utf-8'))
        except Exception:
            return {
                'ok': False,
                'error': 'Не удалось расшифровать ответ. Вероятно, токен не подходит'
            }

        if 'error' in resp_json:
            return {'ok': False, 'error': _device_error(resp_json['error'])}

        return {'ok': True, 'result': resp_json.get('result'), 'payload': resp_json}

    except ValueError as e:
        return {'ok': False, 'error': str(e)}
    except Exception as e:
        return {'ok': False, 'error': f'MiIO: {e}'}


def _parse_token(token_hex):
    if not isinstance(token_hex, str):
        raise ValueError('Токен должен быть строкой из 32 hex-символов')
    token_hex = token_hex.strip()
    if len(token_hex) != 32:
        raise ValueError(f'Токен должен содержать 32 hex-символа, а не {len(token_hex)}')
    try:
        return bytes.fromhex(token_hex)
    except ValueError:
        raise ValueError('Токен содержит недопустимые символы (нужен hex)')


def _device_error(error):
    if isinstance(error, dict):
        code = error.get('code')
        message = error.get('message') or error.get('msg') or ''
        text = str(message).lower()
        if code in (-32601, -32602) or 'not found' in text or 'not support' in text:
            return f'Метод не поддерживается устройством ({code})'
        if code in (-9999, -30001):
            return f'Устройство занято или не готово ({code})'
        return f'Ошибка устройства ({code}): {message}'
    return f'Ошибка устройства: {error}'


def _looks_unsupported(error):
    text = str(error or '').lower()
    return any(marker in text for marker in (
        'не поддерживается', 'not found', 'not support', 'unsupported',
        '-32601', '-32602', 'method',
    ))


def _action_response(resp, success_message):
    if resp.get('ok'):
        return _json_ok(success_message)
    return _json_error(resp.get('error', 'Ошибка устройства'))


def _miio_send(ip, token_hex, method, params):
    """Совместимый wrapper: вернуть JSON-строку ответа."""
    resp = _miio_request(ip, token_hex, method, params)
    if resp.get('ok'):
        return _json_ok(resp.get('result'))
    return _json_error(resp.get('error', 'Ошибка MiIO'))


def _json_ok(result):
    return json.dumps({'status': 'ok', 'result': result}, ensure_ascii=False)


def _json_error(error):
    return json.dumps({'status': 'error', 'error': error}, ensure_ascii=False)
