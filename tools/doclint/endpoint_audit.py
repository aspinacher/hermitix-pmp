#!/usr/bin/env python3
# -*- coding: utf-8 -*-
'''endpoint_audit.py —— 端点契约审计（G159/G160 防呆工具）。

机检分级：
  A（硬门）路径核对：前端 api 客户端端点 vs 后端 Controller 真源；
  B（提示）同路径多客户端：REST 同路径不同动词属常规，仅列出供人工判语义重复；
  C（硬门）常量撞名：跨 api.ts 同名导出 const。

判据：客户端数为 0 视为审计失效；A 或 C 非空即 FAIL。
'''
import glob, io, os, re, sys, collections

ROOT = os.environ.get('HERMITIX_ROOT', r'D:/WorkSpace/hermitix-pmp')
JAVA_BASE = os.path.join(ROOT, 'hermitix-orbit/hermitix-app/src/main/java/cn/hermitix/pmp')
WEB_SRC = os.path.join(ROOT, 'hermitix-web/src')

def norm(p):
    # 模板占位 ${x} 与 Spring 占位 {x} 统一归一为 {}
    p = re.sub(r'\$\{[^}]*\}', '{}', p)
    p = re.sub(r'\{[^}]*\}', '{}', p)
    return p

def strip_query(p):
    return p.split('?')[0]

def controller_endpoints():
    eps = set()
    for f in glob.glob(os.path.join(JAVA_BASE, '*Controller.java')):
        t = io.open(f, encoding='utf-8').read()
        m = re.search(r'@RequestMapping\(\s*"([^"]+)"', t)
        if not m:
            continue
        prefix = m.group(1)
        for mm in re.finditer(r'@(Post|Get|Put|Delete|Patch)Mapping(\(\s*"([^"]*)"\s*\))?', t):
            sub = mm.group(3) if mm.group(3) is not None else ''
            eps.add(norm(strip_query(prefix + sub)))
    return eps

def client_endpoints():
    paths = collections.defaultdict(list)
    consts = collections.defaultdict(list)
    files = set()
    for p in sorted(glob.glob(os.path.join(WEB_SRC, '**/*.api.ts'), recursive=True)):
        name = os.path.basename(p)
        files.add(name)
        for line in io.open(p, encoding='utf-8'):
            s = line.strip()
            if s.startswith('*') or s.startswith('//'):
                continue
            cm = re.search(r'export const (\w+)', s)
            if cm:
                consts[cm.group(1)].append(name)
            for q in [chr(39), chr(34), chr(96)]:
                for mm in re.findall(q + '(/api/v1[^' + q + ']*)' + q, line):
                    paths[norm(strip_query(mm))].append(name)
    return paths, consts, files

def main():
    valid = controller_endpoints()
    paths, consts, files = client_endpoints()
    print('CONTROLLER_ENDPOINTS=' + str(len(valid)))
    print('CLIENT_FILES=' + str(len(files)))
    print('CLIENT_UNIQUE_PATHS=' + str(len(paths)))
    bad = [(k, sorted(set(v))) for k, v in sorted(paths.items()) if k not in valid]
    print('--- A 路径核对（不在 Controller 真源）---')
    for k, v in bad:
        print('  MISMATCH ' + k + ' -> ' + str(v))
    print('A_COUNT=' + str(len(bad)))
    dup = [(k, sorted(set(v))) for k, v in sorted(paths.items()) if len(set(v)) > 1]
    print('--- B 同路径多客户端（提示级：REST 同路径不同动词属常规）---')
    for k, v in dup:
        print('  INFO ' + k + ' -> ' + str(v))
    print('B_COUNT=' + str(len(dup)))
    cdup = [(k, sorted(set(v))) for k, v in sorted(consts.items()) if len(set(v)) > 1]
    print('--- C 常量撞名 ---')
    for k, v in cdup:
        print('  CONST_DUP ' + k + ' -> ' + str(v))
    print('C_COUNT=' + str(len(cdup)))
    ok = len(files) > 0 and not bad and not cdup
    print('GATE=' + ('PASS' if ok else 'FAIL'))
    return 0 if ok else 1

if __name__ == '__main__':
    sys.exit(main())
