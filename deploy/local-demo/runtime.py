import contextlib
import os
from pathlib import Path
import socket
import ssl
import subprocess
import time
import urllib.error
import urllib.request


class DemoError(RuntimeError):
    pass


class DemoStopped(DemoError):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


@contextlib.contextmanager
def lease(directory):
    with (directory / "run.lock").open("a+b") as lock:
        lock.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            raise DemoError("Этот каталог уже занят запущенным стендом") from error
        yield


def private_file(path, content):
    temporary = path.with_suffix(path.suffix + ".tmp")
    descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as file:
        file.write(content)
    temporary.replace(path)


def require_port(port):
    with socket.socket() as listener:
        if os.name == "nt":
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        else:
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            listener.bind(("127.0.0.1", port))
        except OSError as error:
            raise DemoError(f"Порт {port} занят. Освободите его или остановите свой экземпляр стенда") from error


class Runtime:
    def __init__(self, directory: Path):
        self.directory = directory
        self.children = {}

    def start(self, name, args, env, cwd):
        with (self.directory / f"{name}.log").open("wb") as log:
            self.children[name] = subprocess.Popen(
                args, env=env, cwd=cwd, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
            )

    def command(self, label, args, *, env=None, capture=False, timeout=90):
        try:
            result = subprocess.run(
                args, env=env, check=False, stdin=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                stdout=subprocess.PIPE if capture else subprocess.DEVNULL, timeout=timeout,
            )
        except (OSError, subprocess.TimeoutExpired) as error:
            raise DemoError(f"{label}: команда не запустилась или не уложилась в таймаут") from error
        if result.returncode:
            raise DemoError(f"{label}: команда завершилась с кодом {result.returncode}")
        return result.stdout

    def check_running(self):
        if (self.directory / "stop").exists():
            raise DemoStopped("Получен запрос остановки")
        for name, child in self.children.items():
            if child.poll() is not None:
                raise DemoError(f"{name} завершился. Проверьте {name}.log в каталоге стенда")

    def wait_http(self, name, url, expected, *, context=None, data=None, headers=None, matches=None):
        request = urllib.request.Request(url, data=data, headers=headers or {})
        opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), NoRedirect(), urllib.request.HTTPSHandler(context=context)
        )
        deadline = time.monotonic() + 55
        while time.monotonic() < deadline:
            self.check_running()
            try:
                with opener.open(request, timeout=2) as response:
                    if response.status == expected and (matches is None or matches(response.read(65536))):
                        return
            except urllib.error.HTTPError as error:
                with error:
                    if error.code == expected and matches is None:
                        return
            except urllib.error.URLError as error:
                if isinstance(error.reason, ssl.SSLCertVerificationError):
                    raise DemoError(f"{name}: TLS-сертификат не соответствует доверенному CA или имени") from error
            except (TimeoutError, ConnectionError):
                pass
            time.sleep(0.35)
        raise DemoError(f"{name}: ожидаемый ответ не получен")

    def stop(self):
        for child in reversed(self.children.values()):
            if child.poll() is None:
                child.terminate()
                try:
                    child.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait()
