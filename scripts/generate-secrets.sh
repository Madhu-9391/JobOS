#!/usr/bin/env bash
# Replaces every shipped placeholder secret in .env with a real random value - safe to run
# any number of times: it only ever touches a line whose value is STILL the exact literal
# placeholder from .env.example, so it never clobbers a secret you (or a previous run of
# this script) already set for real. A variable that is missing from .env entirely (e.g. a
# .env created before that setting existed) is appended with a freshly generated value.
set -euo pipefail

ENV_FILE="${1:-.env}"

if [ ! -f "$ENV_FILE" ]; then
  echo "No $ENV_FILE found - copy .env.example to $ENV_FILE first." >&2
  exit 1
fi

random_secret() {
  openssl rand -base64 48 2>/dev/null | tr -d '\n' || head -c 64 /dev/urandom | base64 | tr -d '\n'
}

# Exactly 32 random bytes, base64-encoded - the key size AES-256 requires.
random_key32() {
  openssl rand -base64 32 2>/dev/null | tr -d '\n' || head -c 32 /dev/urandom | base64 | tr -d '\n'
}

replace_if_placeholder() {
  local var_name="$1"
  local placeholder="$2"
  local generator="${3:-random_secret}"

  if ! grep -q "^${var_name}=" "$ENV_FILE"; then
    if [ -n "$(tail -c1 "$ENV_FILE")" ]; then
      echo >> "$ENV_FILE"
    fi
    echo "${var_name}=$($generator)" >> "$ENV_FILE"
    echo "  Added a real ${var_name} (it was missing from $ENV_FILE)"
    return
  fi

  local current
  current=$(grep "^${var_name}=" "$ENV_FILE" | head -1 | cut -d'=' -f2-)

  if [ -z "$current" ] || [ "$current" = "$placeholder" ]; then
    local new_value
    new_value=$($generator)
    if [ "$(uname)" = "Darwin" ]; then
      sed -i '' "s#^${var_name}=.*#${var_name}=${new_value}#" "$ENV_FILE"
    else
      sed -i "s#^${var_name}=.*#${var_name}=${new_value}#" "$ENV_FILE"
    fi
    echo "  Generated a real ${var_name}"
  else
    echo "  ${var_name}: already customized, left alone"
  fi
}

echo "==> Checking secrets in $ENV_FILE..."
replace_if_placeholder "JWT_SECRET" "change_this_to_a_long_random_string_in_prod"
replace_if_placeholder "JOBOS_ENCRYPTION_KEY" "change_this_to_a_base64_encoded_32_byte_key" random_key32
replace_if_placeholder "JOBOS_ENCRYPTION_KEY" "am9ib3MtZGV2LWVuY3J5cHRpb24ta2V5LTAwMDAwMDA=" random_key32
replace_if_placeholder "POSTGRES_PASSWORD" "jobos_local_dev_pw"
replace_if_placeholder "RABBITMQ_PASSWORD" "jobos_local_dev_pw"
replace_if_placeholder "MINIO_ROOT_PASSWORD" "jobos_local_dev_pw"
replace_if_placeholder "GRAFANA_ADMIN_PASSWORD" "admin"
replace_if_placeholder "AUTOMATION_API_TOKEN" "jobos-local-automation-token-change-before-production"
replace_if_placeholder "MODEL_PROXY_TOKEN" "jobos-local-model-proxy-token-change-before-production"
echo "==> Done."
