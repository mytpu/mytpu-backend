import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import ssl
import sys
from tempfile import TemporaryDirectory
import time

from runtime import DemoError, DemoStopped, Runtime, lease, private_file, require_port


ROOT = Path(__file__).resolve().parents[2]
WEB = "http://localhost:5173"
IDENTITY = "http://127.0.0.1:8084"
GATEWAY = "https://127.0.0.1:8081"
ASSISTANT = "http://127.0.0.1:8082"
STUB = "http://127.0.0.1:8787"
MATERIAL_DAYS = 30
RENEW_AFTER = (MATERIAL_DAYS - 1) * 86400
PROCESS_ENV = ("PATH", "PATHEXT", "SYSTEMROOT", "WINDIR", "COMSPEC", "TEMP", "TMP", "TMPDIR",
               "HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "LANG", "LC_ALL")
DOCKER_ENV = ("DOCKER_HOST", "DOCKER_CONTEXT", "DOCKER_CONFIG", "XDG_CONFIG_HOME", "XDG_RUNTIME_DIR")
GATEWAY_SECRETS = ("gateway_db_password", "gateway_audit_key", "connector_vault_key")
MODEL_ENV = ("ML_API_KEY", "ML_BASE_URL", "ML_CHAT_MODEL", "ML_TIMEOUT")
SECRETS = ("pg_superuser_password", "gateway_db_password", "rag_db_password",
           "assistant_db_password", "gateway_audit_key", "connector_vault_key", "tls-password")


def selected_environment(*names):
    return {name: os.environ[name] for name in names if name in os.environ}


def current(renew_after):
    now = time.time()
    return type(renew_after) is int and now < renew_after <= now + RENEW_AFTER


def executable(name):
    command = shutil.which(name)
    if not command:
        raise DemoError(f"В PATH нет {name}")
    return command


def jdk(name):
    home = os.environ.get("JAVA_HOME")
    if home:
        command = Path(home) / "bin" / (name + (".exe" if os.name == "nt" else ""))
        if command.is_file():
            return str(command)
    return executable(name)


def jar(module):
    path = ROOT / "services" / module / "target" / f"{module}-1.0-SNAPSHOT.jar"
    if not path.is_file():
        raise DemoError(f"Нет JAR для {module}. Сначала соберите модули из deploy/identity-local.md")
    return str(path)


def prepare_secrets(directory):
    directory.mkdir(mode=0o700, exist_ok=True)
    for name in SECRETS:
        path = directory / name
        if not path.exists():
            private_file(path, secrets.token_urlsafe(32))


def tls_material(runtime, environment, java):
    directory = runtime.directory
    store = directory / "gateway.p12"
    certificate = directory / "gateway.crt"
    truststore = directory / "gateway-truststore"
    pending = directory / "gateway-tls.pending"
    expiration = directory / "gateway-tls.renew"
    try:
        renew_after = int(expiration.read_text(encoding="utf-8")) if expiration.is_file() else None
    except ValueError:
        renew_after = None
    if pending.exists() or not (current(renew_after) and all(path.is_file() for path in (store, certificate, truststore))):
        renew_after = int(time.time()) + RENEW_AFTER
        keytool = jdk("keytool")
        password = ["-storepass:env", "DEMO_TLS_PASSWORD"]
        system_trust = Path(java).resolve().parents[1] / "lib/security/cacerts"
        if not system_trust.is_file():
            raise DemoError("В JDK не найдено основное хранилище сертификатов. Укажите JAVA_HOME")
        with TemporaryDirectory(prefix="gateway-tls-", dir=directory) as staging:
            new_store, new_cert, new_trust = (Path(staging) / path.name for path in (store, certificate, truststore))
            runtime.command("Выпуск сертификата шлюза", [
                keytool, "-genkeypair", "-alias", "gateway", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", str(MATERIAL_DAYS), "-dname", "CN=localhost", "-ext", "SAN=DNS:localhost,IP:127.0.0.1",
                "-storetype", "PKCS12", "-keystore", str(new_store), *password,
            ], env=environment)
            runtime.command("Экспорт сертификата шлюза", [
                keytool, "-exportcert", "-rfc", "-alias", "gateway", "-keystore", str(new_store),
                *password, "-file", str(new_cert),
            ], env=environment)
            shutil.copyfile(system_trust, new_trust)
            runtime.command("Настройка доверия assistant", [
                keytool, "-importcert", "-noprompt", "-alias", "mytpu-local-demo-gateway",
                "-keystore", str(new_trust), "-storepass", "changeit", "-file", str(new_cert),
            ], env=environment)
            # Если замена прервётся, следующий запуск заново соберёт согласованный комплект.
            private_file(pending, "")
            new_store.replace(store)
            new_cert.replace(certificate)
            new_trust.replace(truststore)
            private_file(expiration, str(renew_after))
            pending.unlink()
    try:
        ssl.create_default_context(cafile=str(certificate))
    except (OSError, ssl.SSLError) as error:
        raise DemoError("Сертификат локального шлюза не удалось загрузить") from error
    return store, certificate, truststore


def issue(runtime, environment, java, owner, scopes, roles=None):
    args = [
        java, "-Xmx192m", "-jar", jar("gateway"), "--spring.profiles.active=issue-key,academic-mock,schedule-demo",
        "--kind=server", f"--owner={owner}", f"--scopes={scopes}", f"--days={MATERIAL_DAYS}", "--networks=127.0.0.1/32",
        "--geo=any", "--geo-reason=Локальный демо-стенд",
    ]
    if roles:
        args.append(f"--roles={roles}")
    output = runtime.command("Выпуск локального ключа", args, env=environment, capture=True)
    client = re.search(rb"\bcli_[0-9a-f]{16}\b", output)
    key = re.search(rb"(?m)^(mtpu_[0-9A-Za-z]{49})\r?$", output)
    if not client or not key:
        raise DemoError("Шлюз не вернул идентификатор и ключ в ожидаемом формате")
    return {"id": client.group().decode(), "key": key.group(1).decode()}


def credentials(runtime, environment, java):
    path = runtime.directory / "credentials.json"
    try:
        records = json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}
        renew_after = records.get("renewAfter")
    except (OSError, ValueError, AttributeError) as error:
        raise DemoError("Локальная привязка ключей повреждена. Используйте отдельный каталог стенда") from error
    if not current(renew_after):
        records = {
            "renewAfter": int(time.time()) + RENEW_AFTER,
            "application": issue(runtime, environment, java, "local-demo-app", "academic.read"),
            "assistant": issue(runtime, environment, java, "local-demo-assistant", "rasp.read,docs.read", "chat.service"),
        }
        private_file(path, json.dumps(records))
    try:
        for name in ("application", "assistant"):
            record = records[name]
            if not (re.fullmatch(r"cli_[0-9a-f]{16}", record["id"]) and
                    re.fullmatch(r"mtpu_[0-9A-Za-z]{49}", record["key"])):
                raise ValueError("invalid credential fields")
    except (OSError, TypeError, KeyError, ValueError) as error:
        raise DemoError("Локальная привязка ключей повреждена. Используйте отдельный каталог стенда") from error
    return records


def verify_gateway(runtime, certificate, key):
    context = ssl.create_default_context(cafile=str(certificate))
    runtime.wait_http("Шлюз HTTPS", GATEWAY + "/actuator/health", 200, context=context)
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                       "params": {"name": "academic_read", "arguments": {"resource": "schedule"}}}).encode()
    runtime.wait_http(
        "MCP-ключ и учебный профиль", GATEWAY + "/mcp", 200, context=context, data=body,
        headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"},
        matches=lambda value: b'"session_required"' in value,
    )


def require_local_docker(runtime, docker, environment):
    endpoint = environment.get("DOCKER_HOST", "")
    active_context = runtime.command("Контекст Docker", [
        docker, "context", "inspect", "--format", '{{ (index .Endpoints "docker").Host }}',
    ], env=environment, capture=True, timeout=10).decode().strip()
    if not endpoint and not active_context:
        raise DemoError("Не удалось определить локальный адрес Docker")
    for address in (endpoint, active_context):
        if address and not address.lower().startswith(("unix:///", "npipe:////./pipe/")):
            raise DemoError("Для демо нужен локальный Docker через Unix socket или named pipe")


def run(directory, frontend, model):
    runtime = Runtime(directory)
    secrets_dir = directory / "secrets"
    with lease(directory):
        (directory / "stop").unlink(missing_ok=True)
        if os.environ.get("NODE_TLS_REJECT_UNAUTHORIZED") == "0":
            raise DemoError("Проверка TLS в Node отключена")
        for port in (5173, 8081, 8082, 8084, 18090, 55437) + (() if model else (8787,)):
            require_port(port)
        java, node, docker = jdk("java"), executable("node"), executable("docker")
        base_env = selected_environment(*PROCESS_ENV)
        docker_env = dict(base_env, **selected_environment(*DOCKER_ENV), MYTPU_DEMO_STATE=str(directory))
        require_local_docker(runtime, docker, docker_env)
        vite = frontend / "node_modules/vite/bin/vite.js"
        stub = frontend / "tools/stub-assistant.mjs"
        if not vite.is_file() or (not model and not stub.is_file()):
            raise DemoError("В веб-репозитории не найден Vite или заглушка. Выполните npm ci")
        for module in ("gateway", "identity", "assistant"):
            jar(module)
        if model and not os.environ.get("ML_API_KEY"):
            raise DemoError("В режиме модели задайте ML_API_KEY в окружении")

        prepare_secrets(secrets_dir)
        isolated_config = directory / "isolated-config"
        isolated_config.mkdir(mode=0o700, exist_ok=True)
        spring_env = dict(base_env, SECRETS_DIR=isolated_config.as_posix() + "/")
        gateway_secrets = {name: (secrets_dir / name).read_text(encoding="utf-8") for name in GATEWAY_SECRETS}
        gateway_env = dict(spring_env, **gateway_secrets, **selected_environment("RAG_URL", "rag_internal_key"),
                           GATEWAY_DB_URL="jdbc:postgresql://127.0.0.1:55437/gateway?currentSchema=gateway,public",
                           GATEWAY_IDENTITY_URL=IDENTITY, KEY_GEO_ENABLED="false")
        tls_password = (secrets_dir / "tls-password").read_text(encoding="utf-8")
        store, certificate, truststore = tls_material(runtime, dict(base_env, DEMO_TLS_PASSWORD=tls_password), java)
        chat_key = secrets.token_urlsafe(32)
        project = "mytpu-local-" + hashlib.sha256(str(directory).encode()).hexdigest()[:12]
        compose_env = directory / "compose.env"
        private_file(compose_env, "")
        compose = [docker, "compose", "--project-name", project, "--env-file", str(compose_env),
                   "-f", str(Path(__file__).with_name("compose.yml"))]
        try:
            runtime.command("PostgreSQL", compose + ["up", "-d", "--wait", "--wait-timeout", "90"],
                            env=docker_env, timeout=100)
            runtime.check_running()
            keys = credentials(runtime, gateway_env, java)
            app, service = keys["application"], keys["assistant"]
            runtime.start("identity", [java, "-Xmx128m", "-jar", jar("identity"), "--spring.profiles.active=mock"],
                          dict(base_env, IDENTITY_APPLICATION_ID=app["id"], IDENTITY_WEB_ORIGIN=WEB,
                               IDENTITY_CALLBACK_ORIGIN=WEB, IDENTITY_BIND="127.0.0.1", IDENTITY_PORT="8084",
                               IDENTITY_MOBILE_RETURN="mytpu-demo://auth/return"), ROOT)
            runtime.wait_http("Identity", IDENTITY + "/api/auth/session", 401)
            runtime.start("gateway", [
                java, "-Xmx256m", "-jar", jar("gateway"), "--spring.profiles.active=academic-mock,schedule-demo",
                "--server.address=127.0.0.1", "--server.ssl.enabled=true",
                "--mytpu.admin.bind-address=127.0.0.1",
                "--server.ssl.key-store=" + store.as_uri(), "--server.ssl.key-store-type=PKCS12",
            ], dict(gateway_env, PORT="8081", ADMIN_PORT="18090",
                    SERVER_SSL_KEY_STORE_PASSWORD=tls_password,
                    MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID=app["id"]), ROOT)
            verify_gateway(runtime, certificate, app["key"])

            model_vars = selected_environment(*MODEL_ENV) if model else {
                "ML_API_KEY": "local-placeholder", "ML_BASE_URL": "http://127.0.0.1:1/v1",
            }
            runtime.start("assistant", [
                java, "-Xmx256m", f"-Djavax.net.ssl.trustStore={truststore}",
                "-Djavax.net.ssl.trustStorePassword=changeit", "-jar", jar("assistant"),
                "--spring.profiles.active=demo-chat,schedule-demo",
            ], dict(spring_env, PORT="8082", GATEWAY_URL=GATEWAY, ASSISTANT_IDENTITY_URL=IDENTITY,
                    ASSISTANT_GATEWAY_KEY=service["key"], ASSISTANT_SESSION_CLIENT_ORIGIN="",
                    assistant_client_key=chat_key, MYTPU_ASSISTANT_REQUIRE_CLIENT_AUTH="true",
                    **model_vars), ROOT)
            runtime.wait_http("Assistant", ASSISTANT + "/actuator/health", 200)
            if not model:
                runtime.start("stub", [node, str(stub)], dict(base_env, PORT="8787", DEMO_IDENTITY_URL=IDENTITY), frontend)
                runtime.wait_http("Заглушка чата", STUB + "/health", 200)
            runtime.start("vite", [node, str(vite), "--host", "127.0.0.1", "--port", "5173"], dict(
                base_env, NODE_EXTRA_CA_CERTS=str(certificate), ACADEMIC_GATEWAY_URL=GATEWAY,
                ACADEMIC_MCP_KEY=app["key"], IDENTITY_URL=IDENTITY, AUTH_WEB_ORIGIN=WEB,
                ASSISTANT_URL=ASSISTANT if model else STUB, ASSISTANT_SCHEDULE_URL=ASSISTANT,
                ASSISTANT_SESSION_AUTH="true", ASSISTANT_KEY=chat_key,
            ), frontend)
            runtime.wait_http("Веб-демо", WEB + "/", 200)
            runtime.wait_http("Вход через Vite", WEB + "/api/auth/session", 401)
            runtime.wait_http("Учебный маршрут", WEB + "/api/ai/academic/schedule", 401)
            runtime.wait_http("Демо-календарь", WEB + "/api/ai/schedule/calendar", 401)
            runtime.wait_http("Чат", WEB + "/api/ai/chat", 401,
                              data=b'{}', headers={"Content-Type": "application/json"})
            print(f"{WEB} · вход mock · учебные данные mock · календарь ДЕМО-01 · чат: "
                  f"{'модель' if model else 'заглушка'}. Ctrl+C останавливает стенд.", flush=True)
            while True:
                runtime.check_running()
                time.sleep(0.5)
        finally:
            runtime.stop()
            pending_error = sys.exc_info()[0]
            try:
                runtime.command("Остановка PostgreSQL", compose + ["stop"], env=docker_env, timeout=35)
            except DemoError as error:
                if pending_error is None or issubclass(pending_error, (KeyboardInterrupt, DemoStopped)):
                    raise
                print(error, file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description="Локальный стенд «Мой ТПУ»")
    parser.add_argument("action", choices=("start", "stop"))
    parser.add_argument("--state-dir", required=True, type=Path)
    parser.add_argument("--frontend", type=Path)
    parser.add_argument("--model", action="store_true")
    options = parser.parse_args()
    directory = options.state_dir.resolve()
    try:
        if options.action == "stop":
            if (directory / "run.lock").is_file():
                private_file(directory / "stop", "")
            return
        if options.frontend is None:
            parser.error("start требует --frontend")
        if directory.is_relative_to(ROOT) or directory.is_relative_to(options.frontend.resolve()):
            raise DemoError("Каталог стенда должен находиться вне репозиториев")
        directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        if os.name != "nt" and directory.stat().st_mode & 0o077:
            raise DemoError("Каталог стенда должен быть доступен только своему владельцу")
        run(directory, options.frontend.resolve(), options.model)
    except (KeyboardInterrupt, DemoStopped):
        print("Стенд остановлен")
    except (DemoError, OSError) as error:
        message = str(error) if isinstance(error, DemoError) else "Ошибка каталога или процесса стенда"
        print(message, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
