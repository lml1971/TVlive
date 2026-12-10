import importlib.util
import json

_mod = None


def load(path):
    global _mod
    spec = importlib.util.spec_from_file_location("maoge_live", path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    _mod = m
    return True


def call(name):
    if _mod is None:
        return ""
    fn = getattr(_mod, name, None)
    if fn is None:
        snake = ""
        for ch in name:
            snake += ("_" + ch.lower()) if ch.isupper() else ch
        fn = getattr(_mod, snake, None)
    if fn is None:
        return ""
    try:
        r = fn()
    except TypeError:
        r = fn(None)
    if r is None:
        return ""
    if isinstance(r, (dict, list)):
        return json.dumps(r, ensure_ascii=False)
    return str(r)
