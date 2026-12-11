import json
import os
import subprocess

root = __import__("pathlib").Path(__file__).resolve().parents[2]
npm = ["cmd.exe", "/d", "/c", "npm.cmd"] if os.name == "nt" else ["npm"]
results = {}
for project in ("frontend", "automation"):
    process = subprocess.run(npm + ["audit", "--omit=dev", "--json"], cwd=root / project, capture_output=True, text=True, timeout=900)
    try:
        payload = json.loads(process.stdout)
    except json.JSONDecodeError:
        payload = {"metadata": {"vulnerabilities": {"critical": -1, "high": -1}}, "error": process.stderr[-500:]}
    counts = payload.get("metadata", {}).get("vulnerabilities", {})
    results[project] = {"critical": counts.get("critical", 0), "high": counts.get("high", 0), "moderate": counts.get("moderate", 0), "low": counts.get("low", 0)}
    print(project, json.dumps(results[project]))
pip_check = subprocess.run(["python", "-m", "pip", "check"], cwd=root, capture_output=True, text=True, timeout=300)
print("pip check exit:", pip_check.returncode)
assert all(results[p]["critical"] == 0 and results[p]["high"] == 0 for p in results), results
assert pip_check.returncode == 0, pip_check.stdout + pip_check.stderr
print("PASS: production JavaScript dependency scan has no critical/high advisories; Python dependency consistency verified")
