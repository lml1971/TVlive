"""本地直播服务：在 App 内启动服务端型直播脚本，读取 /all.m3u。

支持：
- 服务端型 Python 脚本（如 ysp-live），自动加 --bind 127.0.0.1 等参数；
- nanoTV 插件型 JS：自动改用同目录同版本 .py 启动服务。
"""

import hashlib
import importlib.util
import os
import re
import socket
import sys
import threading
import time
import urllib.request

try:
    import certifi

    os.environ.setdefault("SSL_CERT_FILE", certifi.where())
except Exception:
    pass

_LOCK = threading.Lock()
_SERVERS = {}
_ERRORS = {}


def _download(url, timeout=30):
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", "replace")


def _free_port():
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]
    finally:
        s.close()


def _http_get(port, path="/all.m3u", timeout=3):
    with urllib.request.urlopen(
            "http://127.0.0.1:%d%s" % (port, path), timeout=timeout) as r:
        return r.read().decode("utf-8", "replace")


def _is_nano(code):
    return ("nanoTV-declaration" in code) or ("nanoService" in code)


def _run(mod, argv, name):
    sys.argv = argv
    try:
        mod.main()
    except SystemExit:
        pass
    except Exception as e:
        _ERRORS[name] = str(e)


def _wait_m3u(port, thread, name, timeout=45.0):
    deadline = time.time() + timeout
    last = ""
    while time.time() < deadline:
        if thread is not None and not thread.is_alive():
            err = _ERRORS.get(name, "")
            raise RuntimeError("本地直播服务已退出" + (("：" + err) if err else ""))
        try:
            text = _http_get(port)
            if text and "#EXTM3U" in text:
                return text
        except Exception as e:
            last = str(e)
        time.sleep(0.4)
    err = _ERRORS.get(name, "")
    raise RuntimeError("本地直播服务启动超时" + (("：" + (err or last)) if (err or last) else ""))


def start(url, data_dir):
    """启动（或复用）本地服务，返回 /all.m3u 文本。"""
    url = (url or "").strip()
    if not url:
        raise ValueError("脚本地址为空")
    with _LOCK:
        entry = _SERVERS.get(url)
        if entry is not None:
            thread = entry.get("thread")
            if thread is not None and thread.is_alive():
                return _wait_m3u(entry["port"], thread, entry["name"])

        code = _download(url)
        py_url = url
        if _is_nano(code):
            if not url.lower().endswith(".js"):
                raise ValueError("该 nanoTV 插件无法在本地启动服务")
            py_url = url[:-3] + ".py"
            code = _download(py_url)
        if not re.search(r"def\s+main\s*\(", code):
            raise ValueError("脚本没有 main()，不是可运行的本地服务脚本")

        port = _free_port()
        os.makedirs(data_dir, exist_ok=True)
        name = "serverlive_" + hashlib.md5(py_url.encode("utf-8")).hexdigest()
        path = os.path.join(data_dir, name + ".py")
        with open(path, "w", encoding="utf-8") as f:
            f.write(code)

        spec = importlib.util.spec_from_file_location(name, path)
        mod = importlib.util.module_from_spec(spec)
        sys.modules[name] = mod
        spec.loader.exec_module(mod)
        if not hasattr(mod, "main"):
            raise ValueError("脚本没有 main()，无法启动本地服务")

        argv = [path, str(port), "--bind", "127.0.0.1"]
        for flag, extra in (("--no-4k", None), ("--no-engine", None),
                            ("--cache-mb", "32"), ("--data-dir", data_dir)):
            if flag in code:
                argv.append(flag)
                if extra is not None:
                    argv.append(extra)

        thread = threading.Thread(target=_run, args=(mod, argv, name),
                                  daemon=True, name="serverlive")
        _SERVERS[url] = {"port": port, "thread": thread, "name": name}
        _ERRORS.pop(name, None)
        thread.start()
        return _wait_m3u(port, thread, name)
