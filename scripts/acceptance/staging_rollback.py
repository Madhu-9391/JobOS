import os
import pathlib
import socket
import subprocess
import time
import urllib.request

from common import ROOT, STATE

for candidate in ("jobos-acceptance-16b246741e-frontend:latest", "jobos-frontend:latest"):
    if subprocess.run(["docker", "image", "inspect", candidate], capture_output=True).returncode == 0:
        baseline = candidate
        break
else:
    raise AssertionError("no cached frontend image available for staging simulation")
candidate_images = [image for image in ("jobos-acceptance-47d6141ec3-frontend:latest", "jobos-frontend:latest", baseline)
                    if image != baseline and subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode == 0]
next_image = candidate_images[0] if candidate_images else baseline

with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    port = probe.getsockname()[1]
out = ROOT / "verification" / ("acceptance-" + STATE["JOBOS_TEST_PROJECT"].replace("jobos-acceptance-", "")) / "evidence"
out.mkdir(parents=True, exist_ok=True)
compose_file = out / "staging-compose.yml"
network_name = STATE["JOBOS_TEST_PROJECT"] + "_jobos-net"
compose_file.write_text(f'''services:
  staging-frontend:
    image: ${{STAGING_FRONTEND_IMAGE}}
    ports:
      - "127.0.0.1:{port}:80"
    networks:
      - acceptance-net
    healthcheck:
      test: ["CMD-SHELL", "wget -q --spider http://127.0.0.1/"]
      interval: 5s
      timeout: 3s
      retries: 10
networks:
  acceptance-net:
    external: true
    name: {network_name}
''', encoding="utf-8")
project = STATE["JOBOS_TEST_PROJECT"] + "-staging"
env = {**os.environ, "STAGING_FRONTEND_IMAGE": baseline, "COMPOSE_ENV_FILES": "", "COMPOSE_DISABLE_ENV_FILE": "1"}
dc = ["docker", "compose", "-f", str(compose_file), "-p", project]


def deploy(image):
    env["STAGING_FRONTEND_IMAGE"] = image
    result = subprocess.run(dc + ["up", "-d", "--force-recreate", "--wait", "--wait-timeout", "300", "staging-frontend"],
                            cwd=ROOT, env=env, check=False, capture_output=True, text=True, timeout=600)
    if result.returncode != 0:
        raise RuntimeError(f"staging deploy failed for {image}: {result.stdout}\n{result.stderr}")
    for _ in range(30):
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/", timeout=10) as response:
                if response.status == 200:
                    image_id = subprocess.run(["docker", "inspect", "-f", "{{.Image}}",
                                                f"{project}-staging-frontend-1"], capture_output=True, text=True).stdout.strip()
                    print(f"PASS: {image} healthy on port {port}; container image={image_id}")
                    return image_id
        except Exception:
            time.sleep(2)
    raise AssertionError(f"staging deployment unhealthy with {image}")


try:
    baseline_id = deploy(baseline)
    candidate_id = deploy(next_image)
    assert candidate_id != baseline_id, "candidate deployment did not change the frontend image"
    rollback_id = deploy(baseline)
    assert rollback_id == baseline_id, "rollback did not restore the baseline frontend image"
    print("PASS: staging deploy, candidate deploy, and rollback verified by image IDs")
finally:
    subprocess.run(dc + ["down", "--remove-orphans"], cwd=ROOT, env=env, capture_output=True, text=True, timeout=300)
print("PASS: staging deploy and rollback simulated on isolated containers; no production host touched")
