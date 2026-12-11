#!/usr/bin/env python3
"""Validate the effective Compose config without printing secrets."""
import json, sys

def validate(config):
    services = config['services']; errors=[]
    for name, service in services.items():
        if name != 'caddy' and service.get('ports'):
            errors.append(f'{name}: unexpected published port')
    core=services['core-api']['environment']
    if str(core.get('JOBOS_COOKIE_SECURE')).lower() != 'true': errors.append('Secure cookies required')
    if str(core.get('JOBOS_PRODUCTION_MODE')).lower() != 'true': errors.append('Production mode required')
    if core.get('SMTP_HOST','').lower() in ('','mailhog','localhost','127.0.0.1'): errors.append('Real SMTP host required')
    if not core.get('SMTP_USERNAME') or not core.get('SMTP_PASSWORD'): errors.append('SMTP credentials required')
    if str(core.get('SMTP_PORT')) != '587': errors.append('Use authenticated STARTTLS SMTP on port 587')
    domain=services['caddy']['environment'].get('DOMAIN','')
    if not domain or '.' not in domain or any(c in domain for c in '/: @') or domain.lower().endswith(('.test','.invalid','.localhost')) or domain.lower() in ('example.com','jobos.example.com'): errors.append('Set a real public domain')
    if core.get('JOBOS_PUBLIC_BASE_URL') != 'https://'+domain: errors.append('Public HTTPS origin mismatch')
    if core.get('AUTOMATION_BASE_URL') != 'http://automation:3100': errors.append('Cloud worker must remain internal; desktop connections use the authenticated outbound relay')
    return errors

if __name__ == '__main__':
    errors=validate(json.load(sys.stdin))
    for error in errors: print(error,file=sys.stderr)
    if errors: sys.exit(1)
    print('PASS: production exposure, SMTP configuration, origin and worker routing checks')
