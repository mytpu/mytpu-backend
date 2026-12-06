import base64
import hashlib
from http.client import HTTPConnection
from http.cookies import SimpleCookie
import json
import secrets
import sys
from urllib.parse import parse_qs, urlencode, urlsplit


HOST = "localhost"
PORT = 5173
ORIGIN = f"http://{HOST}:{PORT}"
GRADES = "/api/ai/academic/grades"
CHAT = "/api/ai/chat"
MESSAGE = {"message": "Как записаться на курс в Moodle?"}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def request(path, expected, *, method="GET", headers=None, body=None):
    connection = HTTPConnection(HOST, PORT, timeout=15)
    try:
        connection.request(method, path, body=body, headers={"Origin": ORIGIN, **(headers or {})})
        response = connection.getresponse()
        require(response.status == expected, f"{method} {urlsplit(path).path}: HTTP {response.status}, ожидался {expected}")
        return response.headers, response.read()
    finally:
        connection.close()


def json_post(path, expected, data, headers=None):
    return request(path, expected, method="POST",
                   headers={"Content-Type": "application/json", **(headers or {})}, body=json.dumps(data))


def query_value(location, field):
    values = parse_qs(urlsplit(location or "").query).get(field, [])
    require(len(values) == 1, f"В ответе входа ожидалось поле {field}")
    return values[0]


def cookie_header(headers, name):
    cookies = SimpleCookie()
    for value in headers.get_all("Set-Cookie", []):
        cookies.load(value)
    require(name in cookies and bool(cookies[name].value), f"В ответе входа ожидалась cookie {name}")
    return {"Cookie": f"{name}={cookies[name].value}"}


def login(start, account):
    started, _ = request(start, 303)
    browser = cookie_header(started, "__Host-mytpu_login")
    state = query_value(started.get("Location"), "state")
    confirmed, _ = request("/api/auth/mock", 303, method="POST",
                           headers={**browser, "Content-Type": "application/x-www-form-urlencoded"},
                           body=urlencode({"state": state, "account": account}))
    callback = urlsplit(confirmed.get("Location", ""))
    require(not callback.netloc and callback.path == "/api/auth/callback", "Неверный callback мока")
    return request(callback.geturl(), 303, headers=browser)[0]


def web_session():
    return cookie_header(login("/api/auth/start", "demo-student"), "__Host-mytpu_session")


def android_session():
    verifier = secrets.token_urlsafe(32)
    digest = hashlib.sha256(verifier.encode()).digest()
    challenge = base64.urlsafe_b64encode(digest).rstrip(b"=").decode()
    callback = login("/api/auth/mobile/start?" + urlencode({"challenge": challenge}), "demo-student-2")
    location = callback.get("Location")
    require(query_value(location, "attempt") == challenge, "Android callback не соответствует начатой попытке")
    _, body = json_post("/api/auth/mobile/exchange", 200, {"code": query_value(location, "code"), "verifier": verifier})
    token = json.loads(body).get("token")
    require(isinstance(token, str) and token, "В ответе входа Android ожидался токен")
    return {"Authorization": f"Bearer {token}"}


def grades(session, score):
    headers, body = request(GRADES, 200, headers=session)
    require(headers.get("Cache-Control") == "no-store", "Оценки должны возвращаться с Cache-Control: no-store")
    grades = json.loads(body)
    require(grades.get("source") == "mock" and [row.get("score") for row in grades.get("items", [])] == [score],
            f"Ожидалась ровно одна оценка {score} для текущей тестовой учётной записи")


def check():
    web = web_session()
    android = android_session()
    grades(web, 86)
    grades(android, 72)
    for session, logout in ((web, "/api/auth/logout"), (android, "/api/auth/mobile/logout")):
        _, body = json_post(CHAT, 200, MESSAGE, session)
        require(bool(json.loads(body).get("message")), "Чат не вернул ответ")
        request(logout, 200, method="POST", headers=session)
        request(GRADES, 401, headers=session)
        json_post(CHAT, 401, MESSAGE, session)
    print("Мок: вход веба и Android, разные оценки, чат и отзыв обеих сессий проверены.")


if __name__ == "__main__":
    try:
        check()
    except (OSError, RuntimeError, ValueError, TypeError) as error:
        print(f"Приёмка не пройдена: {error}", file=sys.stderr)
        raise SystemExit(1)
