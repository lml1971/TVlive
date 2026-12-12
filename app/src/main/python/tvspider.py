import importlib.util
import json

_spider = None
_loaded = ""


def reset():
    global _spider, _loaded
    if _spider is not None:
        try:
            destroy = getattr(_spider, "destroy", None)
            if destroy is not None:
                destroy()
        except Exception:
            pass
    _spider = None
    _loaded = ""


def load(path):
    global _spider, _loaded
    if _spider is not None and _loaded == path:
        return True
    reset()
    spec = importlib.util.spec_from_file_location("maoge_user_spider", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    cls = getattr(mod, "Spider", None)
    _spider = cls() if cls is not None else mod
    _loaded = path
    return True


def _fn(name):
    global _spider
    if _spider is None:
        return None
    fn = getattr(_spider, name, None)
    if fn is None:
        snake = "".join(("_" + c.lower()) if c.isupper() else c for c in name)
        fn = getattr(_spider, snake, None)
    return fn


def call(name, *args):
    fn = _fn(name)
    if fn is None:
        return ""
    last = None
    argv = list(args)
    while True:
        try:
            res = fn(*argv)
            if res is None:
                return ""
            if isinstance(res, (dict, list)):
                return json.dumps(res, ensure_ascii=False)
            return res if isinstance(res, str) else str(res)
        except TypeError as e:
            last = e
            if argv:
                argv = argv[:-1]
                continue
            raise
