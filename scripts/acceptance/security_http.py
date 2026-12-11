import urllib.error
import urllib.parse
import urllib.request

from common import API, ok, register

headers = {"Origin": "https://evil.example.test", "Access-Control-Request-Method": "GET"}

def status(method, path, body=None, extra=None):
    data = None if body is None else __import__("json").dumps(body).encode()
    request = urllib.request.Request(API + path, data=data, method=method,
                                     headers={"Content-Type": "application/json", **(extra or {})})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, response.headers, response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.headers, error.read().decode()

checks = {
    "unauthenticated jobs": status("GET", "/api/jobs")[0] == 401,
    "unauthenticated applications": status("GET", "/api/applications")[0] == 401,
    "invalid login": status("POST", "/api/auth/login", body={"email": "nobody@example.test", "password": "wrong"})[0] == 401,
    "path traversal": status("GET", "/api/../../etc/passwd")[0] in (400, 401, 403, 404),
}
_, cors_headers, _ = status("OPTIONS", "/api/jobs", extra=headers)
checks["malicious CORS origin not allowed"] = cors_headers.get("Access-Control-Allow-Origin") in (None, "", API)

email, _, token = register("security-http")
checks["admin role required"] = status("GET", "/api/admin/stats", extra={"Authorization": "Bearer " + token})[0] == 403
injection = status("GET", "/api/jobs?search=" + urllib.parse.quote("' OR 1=1 --"), extra={"Authorization": "Bearer " + token})
checks["SQL injection probe rejected or neutralized"] = injection[0] in (200, 400) and "org.postgresql" not in injection[2].lower()
xss = status("GET", "/api/jobs?search=" + urllib.parse.quote("<script>alert(1)</script>"), extra={"Authorization": "Bearer " + token})
checks["XSS probe not reflected as executable markup"] = "<script>alert(1)</script>" not in xss[2]
tampered = status("GET", "/api/auth/me", extra={"Authorization": "Bearer forged.signature.token"})
checks["forged bearer token rejected"] = tampered[0] == 401

for name, passed in checks.items():
    print(("PASS " if passed else "FAIL ") + name)
assert all(checks.values()), checks
print("PASS: application security HTTP assertions against isolated running API")
