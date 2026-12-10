import importlib.util
import json

_mod = None
_obj = None


def load(path):
    global _mod, _obj
    spec = importlib.util.spec_from_file_location("maoge_live", path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    _mod = m
    _obj = None
    cls = getattr(m, "Spider", None)
    if isinstance(cls, type):
        try:
            _obj = cls()
        except Exception:
            _obj = None
    return True


def _snake(name):
    out = ""
    for ch in name:
        out += ("_" + ch.lower()) if ch.isupper() else ch
    return out


def _fn(name):
    if _obj is not None:
        fn = getattr(_obj, name, None)
        if callable(fn):
            return fn
    if _mod is None:
        return None
    for cand in (name, _snake(name)):
        fn = getattr(_mod, cand, None)
        if callable(fn):
            return fn
    return None


def _text(r):
    if r is None:
        return ""
    if isinstance(r, (dict, list)):
        return json.dumps(r, ensure_ascii=False)
    return str(r)


def init(extend):
    if _obj is not None:
        fn = getattr(_obj, "init", None)
        if callable(fn):
            try:
                fn(extend)
                return True
            except TypeError:
                try:
                    fn()
                    return True
                except Exception:
                    return False
            except Exception:
                return False
    fn = _fn("init")
    if fn is not None:
        try:
            fn(extend)
            return True
        except TypeError:
            try:
                fn()
                return True
            except Exception:
                return False
        except Exception:
            return False
    return False


def call(name):
    fn = _fn(name)
    if fn is None:
        return ""
    try:
        r = fn()
    except TypeError:
        try:
            r = fn(None)
        except Exception:
            return ""
    except Exception:
        return ""
    return _text(r)


def call_args(name, *args):
    fn = _fn(name)
    if fn is None:
        return ""
    for n in range(len(args), -1, -1):
        try:
            return _text(fn(*args[:n]))
        except TypeError:
            continue
        except Exception:
            return ""
    return ""
