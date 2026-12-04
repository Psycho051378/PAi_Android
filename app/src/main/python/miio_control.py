"""
miio_control.py — управление устройствами Xiaomi MiIO/MIoT через UDP напрямую.

Чистая реализация протокола без сетевых запросов к облаку Xiaomi.
Использует pycryptodome (Crypto.Cipher.AES) для шифрования.
ВАЖНО: Заголовки пакетов MiIO ВСЕГДА используют Big-Endian (>).

Поддерживаются два диалекта:
- legacy miIO: get_prop / set_power / app_start (пылесосы и старые устройства);
- MIoT: get_properties / set_properties (новые устройства).

Для увлажнителей есть таблица схем по модели:
- zhimi.humidifier.ca7 (Smartmi 3 Lite) — MIoT;
- zhimi.humidifier.ca6 / ca4 — MIoT с другим расположением свойств;
- zhimi.humidifier.v1/ca1/cb1/cb2 — legacy miIO.

Неизвестная модель не угадывается: доступны только безопасные
включение/выключение и статус питания, а запись в незнакомые свойства
не выполняется.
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

# ═══════════════════ Схемы увлажнителей ═══════════════════
#
# Каждая схема описывает, где у конкретного семейства лежат свойства.
# Это важно: одинаковые siid/piid у разных моделей означают разное.

SCHEMA_CA7 = {
    "family": "ca7",
    "kind": "miot",
    "props": {
        "power": (2, 1),
        "fault": (2, 2),
        "mode": (2, 3),             # 2 sleep, 3 auto, 4 favorite
        "target_humidity": (2, 5),  # 30..60
        "water_level": (2, 6),      # 0..2
        "auto_drying": (2, 9),
        "status": (2, 11),          # 1 off, 2 humidifying, 3 drying, 4 cleaning
        "humidity": (3, 1),
        "temperature": (3, 2),
        "brightness": (6, 2),       # 0 off, 1 dim, 2 normal
        "alarm": (7, 1),
        "child_lock": (8, 1),
        "actual_speed": (10, 1),
    },
    "mode_codes": {"sleep": 2, "auto": 3, "favorite": 4},
    "mode_names": {2: "sleep", 3: "auto", 4: "favorite"},
    "status_names": {
        1: "off", 2: "humidifying", 3: "air_drying", 4: "self_cleaning"
    },
    "target": (30, 60),
    "water_max": 2,
    "ui_modes": ["auto", "sleep", "favorite"],
}

SCHEMA_CA6 = {
    "family": "ca6",
    "kind": "miot",
    "props": {
        "power": (2, 1),
        "fault": (2, 2),
        "mode": (2, 5),             # 0 favorite, 1 auto, 2 sleep
        "target_humidity": (2, 6),  # 30..60
        "water_level": (2, 7),      # 0..2
        "auto_drying": (2, 8),
        "status": (2, 9),           # 1 off, 2 work, 3 dry, 4 clean
        "humidity": (3, 9),
        "temperature": (3, 7),
        "brightness": (5, 2),
        "alarm": (4, 1),
        "child_lock": (6, 1),
        "actual_speed": (7, 1),
    },
    "mode_codes": {"favorite": 0, "auto": 1, "sleep": 2},
    "mode_names": {0: "favorite", 1: "auto", 2: "sleep"},
    "status_names": {
        1: "off", 2: "humidifying", 3: "air_drying", 4: "self_cleaning"
    },
    "target": (30, 60),
    "water_max": 2,
    "ui_modes": ["auto", "sleep", "favorite"],
}

SCHEMA_CA4 = {
    "family": "ca4",
    "kind": "miot",
    "props": {
        "power": (2, 1),
        "fault": (2, 2),
        "mode": (2, 5),             # 0 auto, 1 low, 2 mid, 3 high
        "target_humidity": (2, 6),  # 30..80
        "water_level": (2, 7),      # 0..128, 127 = бак снят
        "dry": (2, 8),
        "speed_level": (2, 11),
        "temperature": (3, 7),
        "humidity": (3, 9),
        "alarm": (4, 1),
        "brightness": (5, 2),
        "child_lock": (6, 1),
        "actual_speed": (7, 1),
    },
    "mode_codes": {
        "auto": 0, "low": 1, "mid": 2, "high": 3,
        "sleep": 1, "favorite": 2, "silent": 1, "turbo": 3, "max": 3,
    },
    "mode_names": {0: "auto", 1: "low", 2: "mid", 3: "high"},
    "status_names": {},  # у ca4 отдельного status нет — выводим из power
    "target": (30, 80),
    "water_max": 128,
    "ui_modes": ["auto", "sleep", "favorite"],
}

SCHEMA_LEGACY = {
    "family": "legacy",
    "kind": "legacy",
    "status_props": [
        "power", "mode", "humidity", "temperature", "temp_dec",
        "limit_hum", "buzzer", "led_b", "child_lock", "depth",
    ],
    "mode_codes": {
        "auto": "auto",
        "sleep": "silent",
        "favorite": "medium",
        "low": "silent",
        "mid": "medium",
        "high": "high",
        "silent": "silent",
        "turbo": "high",
        "strong": "strong",
    },
    "target": (30, 80),
    "water_max": 128,
    "ui_modes": ["auto", "sleep", "favorite"],
}

_MODEL_CACHE = {}


# ═══════════════════ Точка входа ═══════════════════

def control(ip, token, command, params='{}', device_type='', model=''):
    """
    Выполнить команду управления на устройстве MiIO/MIoT.

    :param ip: IP устройства
    :param token: 32-символьный hex-токен
    :param command: turn_on / turn_off / status / set_mode / set_humidity ...
    :param params: JSON-строка с параметрами команды
    :param device_type: HUMIDIFIER / VACUUM / LIGHT / OTHER (подсказка профиля)
    :param model: модель из метаданных (если известна)
    """
    try:
        p = json.loads(params) if params and params != '{}' else {}
        if not isinstance(p, dict):
            p = {}

        profile = _normalize_profile(
            device_type or p.get('deviceType') or p.get('device_type') or ''
        )
        if profile == 'humidifier':
            return _humidifier_control(ip, token, command, p, model)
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


# ═══════════════════ Legacy miIO (не увлажнитель) ═══════════════════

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


# ═══════════════════ Увлажнители: маршрутизация по модели ═══════════════════

def _humidifier_control(ip, token, command, p, model):
    model = _resolve_model(ip, token, model)
    schema = _schema_for_model(model)

    if schema is None:
        return _unknown_humidifier_control(ip, token, command, p, model)
    if schema['kind'] == 'legacy':
        return _legacy_humidifier_control(ip, token, command, p, schema, model)
    return _miot_humidifier_control(ip, token, command, p, schema, model)


def _resolve_model(ip, token, model):
    """Модель из метаданных или miIO.info; кешируется по IP + токену."""
    model = str(model or '').strip()
    if model:
        _MODEL_CACHE[_model_key(ip, token)] = model
        return model

    key = _model_key(ip, token)
    cached = _MODEL_CACHE.get(key)
    if cached:
        return cached

    info = _miio_request(ip, token, 'miIO.info', [])
    if info.get('ok') and isinstance(info.get('result'), dict):
        found = info['result'].get('model') or ''
        if found:
            _MODEL_CACHE[key] = found
            return found
    return ''


def _model_key(ip, token):
    # Хеш, чтобы не держать токен в памяти в открытом виде.
    digest = hashlib.sha256(str(token).encode('utf-8')).hexdigest()[:12]
    return f'{ip}:{digest}'


def _schema_for_model(model):
    text = str(model or '').lower()
    if 'zhimi.humidifier.ca7' in text:
        return SCHEMA_CA7
    if 'zhimi.humidifier.ca6' in text:
        return SCHEMA_CA6
    if 'zhimi.humidifier.ca4' in text:
        return SCHEMA_CA4
    if any(marker in text for marker in (
        'zhimi.humidifier.v1',
        'zhimi.humidifier.ca1',
        'zhimi.humidifier.cb1',
        'zhimi.humidifier.cb2',
    )):
        return SCHEMA_LEGACY
    return None


# ═══════════════════ MIoT-увлажнитель ═══════════════════

def _miot_humidifier_control(ip, token, command, p, schema, model):
    props = schema['props']

    if command in ('turn_on', 'power_on', 'start'):
        return _action_response(
            _miot_set_request(ip, token, *props['power'], True),
            'увлажнитель включён'
        )

    if command in ('turn_off', 'power_off', 'stop'):
        return _action_response(
            _miot_set_request(ip, token, *props['power'], False),
            'увлажнитель выключен'
        )

    if command == 'status':
        return _humidifier_status(ip, token, schema)

    if command in ('set_mode', 'mode'):
        mode = _mode_code_for_schema(p.get('mode', p.get('value', 'auto')), schema)
        if mode is None:
            modes = ', '.join(schema.get('ui_modes', ['auto', 'sleep', 'favorite']))
            return _json_error(f'Поддерживаемые режимы: {modes}')
        if 'mode' not in props:
            return _json_error('Смена режима не поддерживается этой моделью')
        return _action_response(
            _miot_set_request(ip, token, *props['mode'], mode),
            'режим изменён'
        )

    if command in ('set_humidity', 'set_target_humidity', 'set_target_humidity_level'):
        if 'target_humidity' not in props:
            return _json_error('Целевая влажность не поддерживается этой моделью')
        level = _target_humidity(
            p.get('level', p.get('humidity', p.get('value', 50))),
            schema
        )
        return _action_response(
            _miot_set_request(ip, token, *props['target_humidity'], level),
            f'целевая влажность {level}%'
        )

    if command == 'set_brightness':
        if 'brightness' not in props:
            return _json_error('Яркость экрана не поддерживается этой моделью')
        level = _screen_level(p.get('level', p.get('value', 2)))
        return _action_response(
            _miot_set_request(ip, token, *props['brightness'], level),
            'яркость экрана изменена'
        )

    if command == 'charge':
        return _json_error('У увлажнителя нет зарядной базы')

    if command == 'custom':
        method = p.get('method', 'get_properties')
        args = p.get('args', [])
        return _miio_send(ip, token, method, args)

    return _json_error(f'Неизвестная команда: {command}')


def _humidifier_status(ip, token, schema):
    props = schema['props']
    pairs = list(props.values())
    key_by_pair = {pair: key for key, pair in props.items()}

    resp = _miot_get_request(ip, token, pairs)
    if not resp.get('ok'):
        return _json_error(resp.get('error', 'Устройство не ответило'))

    values = {
        key_by_pair[pair]: value
        for pair, value in resp['values'].items()
        if pair in key_by_pair
    }
    result = {}

    power = values.get('power')
    if power is not None:
        result['power'] = bool(power)

    fault = values.get('fault')
    if fault:
        result['fault'] = fault

    mode_code = values.get('mode')
    if mode_code is not None:
        result['mode'] = schema['mode_names'].get(mode_code, str(mode_code))
        result['mode_code'] = mode_code

    status_code = values.get('status')
    if status_code is not None:
        result['status'] = schema['status_names'].get(status_code, str(status_code))
        result['status_code'] = status_code
    elif power is not None:
        result['status'] = 'humidifying' if power else 'off'

    target = values.get('target_humidity')
    if target is not None:
        result['target_humidity'] = target

    raw_water = values.get('water_level')
    if raw_water is not None:
        water, detached = _normalize_water(raw_water, schema)
        if detached:
            result['water_tank_detached'] = True
        if water is not None:
            result['water_level'] = water
            result['water_level_max'] = 2 if schema['water_max'] == 2 else 100

    humidity = values.get('humidity')
    if humidity is not None:
        result['humidity'] = humidity

    temperature = values.get('temperature')
    if temperature is not None:
        result['temperature'] = temperature

    brightness = values.get('brightness')
    if brightness is not None:
        result['screen_brightness'] = brightness

    alarm = values.get('alarm')
    if alarm is not None:
        result['alarm'] = bool(alarm)

    child_lock = values.get('child_lock')
    if child_lock is not None:
        result['child_lock'] = bool(child_lock)

    actual_speed = values.get('actual_speed')
    if actual_speed is not None:
        result['actual_speed'] = actual_speed

    drying = values.get('auto_drying')
    if drying is None:
        drying = values.get('dry')
    if drying is not None:
        result['automatic_air_drying'] = bool(drying)

    return _json_ok(result)


def _normalize_water(raw, schema):
    try:
        value = int(raw)
    except (TypeError, ValueError):
        return None, False

    if value >= 127:
        return None, True
    if value < 0:
        value = 0
    if schema.get('water_max') == 2:
        return value, False
    return int(min(value / 1.2, 100)), False


def _mode_code_for_schema(value, schema):
    if isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        code = int(value)
        return code if code in schema['mode_names'] else None

    text = str(value or '').strip().lower()
    aliases = {
        'night': 'sleep', 'ночь': 'sleep', 'тихий': 'sleep',
        'silent': 'sleep', 'low': 'sleep',
        'избранное': 'favorite', 'fav': 'favorite', 'комфорт': 'favorite',
        'manual': 'favorite', 'medium': 'favorite', 'mid': 'favorite',
        'авто': 'auto', 'автоматический': 'auto',
        'high': 'high', 'max': 'high', 'turbo': 'high', 'strong': 'high',
    }
    canonical = aliases.get(text, text)
    if canonical in schema['mode_codes']:
        return schema['mode_codes'][canonical]
    if text in schema['mode_codes']:
        return schema['mode_codes'][text]
    return None


def _target_humidity(value, schema):
    low, high = schema['target']
    level = _clamp(_int(value, 50), low, high)
    if schema['kind'] == 'legacy':
        level = int(round(level / 10.0) * 10)
        level = _clamp(level, low, high)
    return level


# ═══════════════════ Legacy-увлажнитель ═══════════════════

def _legacy_humidifier_control(ip, token, command, p, schema, model):
    if command in ('turn_on', 'power_on', 'start'):
        return _action_response(
            _miio_request(ip, token, 'set_power', ['on']),
            'увлажнитель включён'
        )

    if command in ('turn_off', 'power_off', 'stop'):
        return _action_response(
            _miio_request(ip, token, 'set_power', ['off']),
            'увлажнитель выключен'
        )

    if command == 'status':
        return _legacy_humidifier_status(ip, token, schema)

    if command in ('set_mode', 'mode'):
        mode = _mode_code_for_schema(p.get('mode', p.get('value', 'auto')), schema)
        if mode is None:
            modes = ', '.join(schema.get('ui_modes', ['auto', 'sleep', 'favorite']))
            return _json_error(f'Поддерживаемые режимы: {modes}')

        resp = _miio_request(ip, token, 'set_mode', [mode])
        # Некоторые прошивки не дают менять режим на выключенном устройстве.
        if not resp.get('ok') and '-6011' in str(resp.get('error', '')):
            _miio_request(ip, token, 'set_power', ['on'])
            resp = _miio_request(ip, token, 'set_mode', [mode])
        return _action_response(resp, 'режим изменён')

    if command in ('set_humidity', 'set_target_humidity', 'set_target_humidity_level'):
        level = _target_humidity(
            p.get('level', p.get('humidity', p.get('value', 50))),
            schema
        )
        return _action_response(
            _miio_request(ip, token, 'set_limit_hum', [level]),
            f'целевая влажность {level}%'
        )

    if command == 'set_brightness':
        level = _screen_level(p.get('level', p.get('value', 2)))
        value = str(level) if any(x in str(model).lower() for x in ('ca1', 'cb1')) else level
        return _action_response(
            _miio_request(ip, token, 'set_led_b', [value]),
            'яркость экрана изменена'
        )

    if command == 'charge':
        return _json_error('У увлажнителя нет зарядной базы')

    if command == 'custom':
        method = p.get('method', 'get_prop')
        args = p.get('args', [])
        return _miio_send(ip, token, method, args)

    return _json_error(f'Неизвестная команда: {command}')


def _legacy_humidifier_status(ip, token, schema):
    props = schema['status_props']
    resp = _miio_request(ip, token, 'get_prop', props)
    values = {}

    if resp.get('ok') and isinstance(resp.get('result'), list):
        for index, key in enumerate(props):
            if index < len(resp['result']):
                values[key] = resp['result'][index]
    else:
        # CA1/CB1/CB2 ограничены одним свойством на запрос.
        for key in ('power', 'mode', 'humidity', 'limit_hum'):
            one = _miio_request(ip, token, 'get_prop', [key])
            if one.get('ok') and isinstance(one.get('result'), list) and one['result']:
                values[key] = one['result'][0]

    if not values:
        return _json_error('Устройство не ответило на get_prop')

    result = {}
    power = _on_off(values.get('power'))
    if power is not None:
        result['power'] = power
        result['status'] = 'humidifying' if power else 'off'

    mode = str(values.get('mode', '')).lower()
    if mode and mode != 'none':
        result['mode'] = {
            'silent': 'sleep', 'medium': 'favorite',
            'high': 'high', 'strong': 'high',
        }.get(mode, mode)

    humidity = values.get('humidity')
    if humidity not in (None, '', 'unknown'):
        result['humidity'] = _int(humidity, 0)

    temperature = values.get('temperature')
    if temperature in (None, '', 'unknown'):
        temp_dec = values.get('temp_dec')
        temperature = _int(temp_dec, 0) / 10.0 if temp_dec not in (None, '', 'unknown') else None
    if temperature not in (None, '', 'unknown'):
        result['temperature'] = float(temperature)

    target = values.get('limit_hum')
    if target not in (None, '', 'unknown'):
        result['target_humidity'] = _int(target, 50)

    depth = values.get('depth')
    if depth not in (None, '', 'unknown'):
        water, detached = _normalize_water(depth, {'water_max': 128})
        if detached:
            result['water_tank_detached'] = True
        if water is not None:
            result['water_level'] = water
            result['water_level_max'] = 100

    child_lock = _on_off(values.get('child_lock'))
    if child_lock is not None:
        result['child_lock'] = child_lock

    led = values.get('led_b')
    if led not in (None, '', 'unknown'):
        result['screen_brightness'] = _int(led, 0)

    return _json_ok(result)


def _on_off(value):
    if isinstance(value, bool):
        return value
    text = str(value or '').strip().lower()
    if text == 'on':
        return True
    if text == 'off':
        return False
    return None


# ═══════════════════ Неизвестная модель увлажнителя ═══════════════════

def _unknown_humidifier_control(ip, token, command, p, model):
    if command in ('turn_on', 'power_on', 'start', 'turn_off', 'power_off', 'stop'):
        value = command in ('turn_on', 'power_on', 'start')
        resp = _miot_set_request(ip, token, 2, 1, value)
        if not resp.get('ok') and _looks_unsupported(resp.get('error', '')):
            resp = _miio_request(ip, token, 'set_power', ['on' if value else 'off'])
        return _action_response(resp, 'включено' if value else 'выключено')

    if command == 'status':
        miot = _miot_get_request(ip, token, [(2, 1)])
        if miot.get('ok'):
            value = miot['values'].get((2, 1))
            return _json_ok({
                'power': bool(value) if value is not None else None,
                'limited': True,
            })

        legacy = _miio_request(ip, token, 'get_prop', ['power'])
        if legacy.get('ok') and isinstance(legacy.get('result'), list) and legacy['result']:
            power = _on_off(legacy['result'][0])
            return _json_ok({'power': power, 'limited': True})

        return _json_error('Устройство не ответило на запрос статуса')

    if command == 'custom':
        method = p.get('method', 'get_properties')
        args = p.get('args', [])
        return _miio_send(ip, token, method, args)

    label = model or 'неизвестная модель'
    return _json_error(
        f"Модель '{label}' не в таблице схем. "
        f"Доступно только включение/выключение и статус питания."
    )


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
