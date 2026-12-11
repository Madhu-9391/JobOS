#!/usr/bin/env python3
"""Reject ambiguous YAML before Compose merges the two deployment models."""
from pathlib import Path
import sys
import yaml

class StrictLoader(yaml.SafeLoader):
    pass

def unique_mapping(loader, node):
    loader.flatten_mapping(node)
    result = {}
    for key_node, value_node in node.value:
        key = loader.construct_object(key_node)
        if key in result:
            raise ValueError(f'duplicate key {key!r} at line {key_node.start_mark.line+1}')
        result[key] = loader.construct_object(value_node)
    return result

StrictLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, unique_mapping)
StrictLoader.add_constructor('!reset', lambda loader, node: loader.construct_sequence(node))

def load(path):
    return yaml.load(Path(path).read_text(), Loader=StrictLoader)

def validate(root):
    base = load(root / 'docker-compose.yml')['services']
    prod = load(root / 'docker-compose.prod.yml')['services']
    assert set(prod) <= set(base) | {'caddy'}, 'Unknown overlay service'
    caddy = prod['caddy']
    assert set(caddy['depends_on']) == {'core-api', 'frontend'}, 'Caddy dependency mismatch'
    assert all(v == {'condition': 'service_healthy'} for v in caddy['depends_on'].values())
    assert set(caddy['ports']) == {'80:80', '443:443'}, 'Public listener mismatch'
    for name, service in base.items():
        if service.get('ports'):
            assert prod.get(name, {}).get('ports') == [], f'{name} ports not reset'
    for name, ip in {'caddy':'172.29.240.2','automation':'172.29.240.10','core-api':'172.29.240.20','model-proxy':'172.29.240.31'}.items():
        assert prod[name]['networks']['jobos-net']['ipv4_address'] == ip, f'{name} IP does not match security policy'

if __name__ == '__main__':
    try:
        validate(Path(__file__).resolve().parents[1])
    except (ValueError, KeyError, AssertionError, yaml.YAMLError) as error:
        print(f'FAIL: {error}', file=sys.stderr); sys.exit(1)
    print('PASS: unique Compose YAML keys, overlay exposure, health dependencies and security IPs')
