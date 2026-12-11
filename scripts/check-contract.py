#!/usr/bin/env python3
"""Frontend/backend contract check. Compares every API call the frontend makes with the backend's
controllers: does it hit a real endpoint, do the response types agree field-for-field, and do request
bodies and query parameters line up?

    python3 scripts/check-contract.py          # Python 3 standard library only; exit 1 if anything disagrees

It is a regex-based reader, not a compiler: it understands this codebase's conventions (records and
Lombok DTOs, ResponseEntity<T>, apiClient.<verb><T>(...)). Calls it cannot parse are skipped, never
guessed at. Run it whenever you add or change an endpoint or an api/*.ts module."""
import glob, os, re, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BJ = f'{ROOT}/backend/core-api/src/main/java'
FS = f'{ROOT}/frontend/src'

def balanced(s, i, open_c, close_c):
    """s[i] == open_c -> index just past the matching close."""
    depth = 0
    for j in range(i, len(s)):
        if s[j] == open_c: depth += 1
        elif s[j] == close_c:
            depth -= 1
            if depth == 0: return j + 1
    return len(s)

def split_top(s, sep=','):
    parts, depth, cur = [], 0, ''
    for ch in s:
        if ch in '<([{': depth += 1
        elif ch in '>)]}': depth -= 1
        if ch == sep and depth == 0: parts.append(cur); cur = ''
        else: cur += ch
    if cur.strip(): parts.append(cur)
    return parts

# ------------------------------------------------------------------ backend
def strip_comments(src):
    src = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
    return re.sub(r'(?<![:"])//[^\n]*', '', src)
java_files = {f: strip_comments(open(f, encoding='utf-8').read()) for f in glob.glob(f'{BJ}/**/*.java', recursive=True)}

def java_dto(name):
    """-> {field: (javaType, required)} for a record or Lombok class named `name`, or None."""
    if not re.fullmatch(r'[\w.]+', name):
        return None
    name = re.escape(name.rsplit('.', 1)[-1])
    for src in java_files.values():
        m = re.search(rf'\brecord\s+{name}\s*\(', src)
        if m:
            end = balanced(src, m.end() - 1, '(', ')')
            fields = {}
            for comp in split_top(src[m.end():end - 1]):
                required = bool(re.search(r'@(NotNull|NotBlank|NotEmpty)\b', comp))
                clean = re.sub(r'@\w+(\([^)]*\))?', '', comp).strip()
                typ, fname = clean.rsplit(None, 1)
                fields[fname] = (typ.strip(), required)
            return fields
        m = re.search(rf'\bclass\s+{name}\b[^{{]*\{{', src)
        if m:
            body = src[m.end():balanced(src, m.end() - 1, '{', '}')]
            fields = {}
            for fm in re.finditer(r'private\s+(?!static)(?:final\s+)?([\w<>\[\], ?.]+?)\s+(\w+)\s*(?:=[^;]*)?;', body):
                fields[fm.group(2)] = (fm.group(1).strip(), False)
            return fields
    return None

endpoints = []   # dicts: method, path, ret, body_type, req_params, file, name
for f, src in java_files.items():
    if not f.endswith('Controller.java'): continue
    base = re.search(r'@RequestMapping\("([^"]*)"\)', src)
    base = base.group(1) if base else ''
    for m in re.finditer(r'@(Get|Post|Put|Patch|Delete)Mapping(?:\(([^)]*)\))?', src):
        args = m.group(2) or ''
        pm = re.search(r'"([^"]*)"', args)
        sub = pm.group(1) if pm else ''
        sig = re.compile(r'public\s+([\w<>\[\],.? ]+?)\s+(\w+)\s*\(').search(src, m.end())
        pstart = sig.end() - 1
        params = src[pstart + 1:balanced(src, pstart, '(', ')') - 1]
        body_type, req_params = None, []
        for p in split_top(params):
            tm = re.search(r'([\w<>\[\],.?]+)\s+(\w+)\s*$', re.sub(r'@\w+(\([^)]*\))?', '', p).strip())
            if '@RequestBody' in p and tm: body_type = tm.group(1)
            if '@RequestParam' in p and tm:
                nm = re.search(r'@RequestParam\((?:value\s*=\s*|name\s*=\s*)?"([^"]+)"', p)
                req_params.append(nm.group(1) if nm else tm.group(2))
        endpoints.append(dict(method=m.group(1).upper(), path=(base + sub).rstrip('/') or '/', ret=sig.group(1).strip(),
                              body_type=body_type, req_params=req_params, mapping_args=args, file=os.path.basename(f), name=sig.group(2)))

def norm_path(p): return re.sub(r'\{[^}]*\}', '{}', p.split('?')[0]).rstrip('/')
by_key = {(e['method'], norm_path(e['path'])): e for e in endpoints}

# ------------------------------------------------------------------ frontend
ts_files = {f: strip_comments(open(f, encoding='utf-8').read()) for f in glob.glob(f'{FS}/**/*.ts*', recursive=True)}
ts_interfaces = {}
for src in ts_files.values():
    for m in re.finditer(r'(?:export\s+)?interface\s+(\w+)(?:<[^>]*>)?\s*(?:extends\s+[^{]+)?\{', src):
        body = src[m.end():balanced(src, m.end() - 1, '{', '}') - 1]
        # only top-level members: blank out nested { ... } so an inline object type's inner fields are not mistaken for outer ones
        flat, depth = '', 0
        for ch in body:
            if ch == '{': depth += 1; flat += '{' if depth == 1 else ''
            elif ch == '}':
                depth -= 1
                if depth == 0: flat += '}'
            elif depth == 0 or ch == '\n': flat += ch
        fields = {}
        for fm in re.finditer(r'(?:^|(?<=;))\s*(\w+)(\?)?\s*:\s*([^;\n]+)', flat, re.M):
            fields[fm.group(1)] = (fm.group(3).strip(), bool(fm.group(2)))
        ts_interfaces[m.group(1)] = fields

calls = []
for f, src in ts_files.items():
    for m in re.finditer(r'apiClient\s*\.\s*(get|post|put|patch|delete)\s*(?:<)?', src):
        i = m.end()
        gen = None
        if src[m.end() - 1] == '<':
            j = balanced(src, m.end() - 1, '<', '>'); gen = src[m.end():j - 1].strip(); i = j
        pi = src.index('(', i)
        call = src[pi + 1:balanced(src, pi, '(', ')') - 1]
        args = split_top(call)
        um = re.fullmatch(r'\s*(`[^`]*`|"[^"]*"|\'[^\']*\')', args[0].strip()) if args else None
        if not um: continue
        url = re.sub(r'\$\{[^}]*\}', '{}', um.group(1)[1:-1])
        # the enclosing function, for resolving a body that is a parameter
        fn = None
        for fm in re.finditer(r'(?:export\s+)?(?:async\s+)?function\s+(\w+)\s*\(', src[:m.start()]): fn = fm
        fparams = {}
        if fn:
            ps = fn.end() - 1
            for p in split_top(src[ps + 1:balanced(src, ps, '(', ')') - 1]):
                if ':' in p: n, t = p.split(':', 1); fparams[n.strip().rstrip('?')] = t.strip()
        calls.append(dict(file=os.path.relpath(f, FS), method=m.group(1).upper(), url=url, gen=gen,
                          args=args, fparams=fparams, fn=fn.group(1) if fn else '?'))

# ------------------------------------------------------------------ type compatibility
def ts_kind(t):
    t = t.strip().replace(' ', '')
    if t.endswith('[]') or t.startswith('Array<'): return 'array'
    base = t.split('|')[0]
    if base in ('string', 'boolean', 'number'): return base
    if re.fullmatch(r'("[^"]*"\|?)+', t): return 'string'
    return 'other'
def java_kind(t):
    t = t.strip()
    if t.startswith(('List<', 'Set<', 'Collection<')) or t.endswith('[]'): return 'array'
    if t in ('String', 'UUID', 'Instant', 'LocalDate', 'LocalDateTime', 'OffsetDateTime', 'ZonedDateTime'): return 'string'
    if t in ('boolean', 'Boolean'): return 'boolean'
    if t in ('int', 'long', 'double', 'float', 'short', 'Integer', 'Long', 'Double', 'Float', 'BigDecimal', 'Short'): return 'number'
    if t in ('Map<String,Object>', 'JsonNode', 'Object'): return 'other'
    return 'other'   # enums and nested DTOs: compared structurally elsewhere or skipped

problems, notes = [], []
unused = set(by_key)
for c in calls:
    key = (c['method'], norm_path(c['url']))
    ep = by_key.get(key)
    where = f"{c['file']} {c['fn']}()"
    if ep is None:
        problems.append(f"[NO ENDPOINT] {where}: {c['method']} {c['url']} - no backend controller maps this"); continue
    unused.discard(key)
    # response
    if c['gen'] and ep['ret'].startswith('ResponseEntity<'):
        inner = ep['ret'][len('ResponseEntity<'):-1].strip()
        list_match = re.fullmatch(r'(?:java\.util\.)?List<(.+)>', inner)
        is_list_be = list_match is not None
        inner_name = list_match.group(1) if list_match else inner
        serialized_json = inner == 'byte[]' and re.search(
            r'produces\s*=\s*(?:"application/json"|[\w.]*APPLICATION_JSON_VALUE\b)',
            ep['mapping_args'],
        )
        if serialized_json:
            notes.append(f"{where}: {ep['file']}.{ep['name']} returns serialized JSON; its shape is checked at runtime")
        is_list_fe = c['gen'].strip().endswith('[]')
        fe_name = c['gen'].strip().replace('[]', '').split('|')[0].strip()
        if not serialized_json and is_list_be != is_list_fe and inner != 'Void':
            problems.append(f"[SHAPE] {where}: frontend expects {'an array' if is_list_fe else 'an object'} but {ep['file']}.{ep['name']} returns {inner}")
        be, fe = java_dto(inner_name), ts_interfaces.get(fe_name)
        if be and fe:
            for fname, (ftype, _) in fe.items():
                if fname not in be:
                    problems.append(f"[MISSING FIELD] {where}: {fe_name}.{fname} is expected by the frontend but {inner_name} never sends it")
                else:
                    fk, bk = ts_kind(ftype), java_kind(be[fname][0])
                    if 'other' not in (fk, bk) and fk != bk:
                        problems.append(f"[TYPE] {where}: {fe_name}.{fname} is {ftype} in TypeScript but {be[fname][0]} in {inner_name}")
            extra = sorted(set(be) - set(fe))
            if extra: notes.append(f"{where}: {inner_name} sends {extra} which {fe_name} does not declare")
    # request body
    if c['method'] in ('POST', 'PUT', 'PATCH') and len(c['args']) > 1 and ep['body_type']:
        arg = c['args'][1].strip()
        sent = None
        if arg.startswith('{'):
            sent = {re.split(r'\s*:', k.strip())[0].strip() for k in split_top(arg[1:-1]) if k.strip() and not k.strip().startswith('...')}
        elif arg in c['fparams']:
            tname = re.sub(r'[\[\]]', '', c['fparams'][arg]).split('|')[0].strip()
            if tname in ts_interfaces: sent = set(ts_interfaces[tname])
            elif tname.startswith('{'):
                sent = {re.split(r'\s*\??:', k.strip())[0].strip() for k in re.split(r'[;,]', tname[1:-1]) if k.strip()}
        be = java_dto(ep['body_type'])
        if sent is not None and be:
            for s in sorted(sent - set(be)):
                problems.append(f"[REQUEST FIELD] {where}: sends '{s}' but {ep['body_type']} has no such field (ignored by the server)")
            for r in sorted(n for n, (_, req) in be.items() if req and n not in sent):
                problems.append(f"[REQUIRED FIELD] {where}: {ep['body_type']}.{r} is required by the server but the frontend does not send it")
    # query parameters
    for a in c['args'][1:]:
        pm = re.search(r'params\s*:\s*\{([^}]*)\}', a)
        if pm:
            for k in split_top(pm.group(1)):
                name = re.split(r'\s*:', k.strip())[0].strip()
                if name and name not in ep['req_params']:
                    problems.append(f"[QUERY PARAM] {where}: sends ?{name}= but {ep['file']}.{ep['name']} only reads {ep['req_params'] or 'none'}")

print(f"backend endpoints: {len(endpoints)}   frontend calls: {len(calls)}")
print(f"\n=== PROBLEMS ({len(problems)}) ===")
for p in problems: print(' ', p)
print(f"\n=== backend endpoints nothing in the frontend calls ({len(unused)}) ===")
for m, p in sorted(unused): print(f"  {m:6} {by_key[(m, p)]['path']}   ({by_key[(m, p)]['file']})")
print(f"\n=== informational: fields the backend sends that the frontend type ignores ({len(notes)}) ===")
for n in notes[:25]: print(' ', n)
if len(notes) > 25: print(f"  ... and {len(notes) - 25} more")
sys.exit(1 if problems else 0)
