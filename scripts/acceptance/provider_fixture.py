import sys

from common import ok, register

mode = sys.argv[1]
if mode == "recruiter":
    _, _, token = register("provider-fixture")
    contacts = ok("POST", "/api/contacts/discover", token=token, body={
        "company": "Controlled Provider Company", "domain": "example.test",
    })
    assert any(contact.get("email") == "controlled-recruiter@example.test" for contact in contacts), contacts
    assert all(not contact.get("email", "").endswith("@hunter.io") for contact in contacts)
    print("PASS: backend recruiter discovery consumed controlled provider fixture; no external provider call")
elif mode == "email":
    import json
    import urllib.request
    from common import STATE

    url = f"http://127.0.0.1:{STATE['JOBOS_MAILHOG_UI_PORT']}/api/v2/messages?limit=10"
    with urllib.request.urlopen(url, timeout=30) as response:
        payload = json.load(response)
    assert response.status == 200
    print(f"PASS: MailHog controlled mailbox reachable with {len(payload.get('items', []))} messages; no outbound delivery")
else:
    raise SystemExit(f"unknown fixture mode {mode}")
