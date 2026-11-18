# -*- coding: utf-8 -*-
"""
契约一致性门禁：不依赖 Maven / Java，本机可直接跑。

    "D:/Anaconda/python.exe" tools/verify_contract.py

比对四组东西：
  1) api-contract.md §4 端点表  ↔  Java @XxxMapping 注解路径
  2) §1.6 错误码表             ↔  ErrorCode 枚举常量
  3) §2 九张表字段             ↔  sql/schema.sql 的 CREATE TABLE
  4) §5 十八份 JSON 样例 key   ↔  StubFixtures.payload() 里 row(...) 的 key
另检查 seed 冻结、版本号、S1/S2/S3 三份样例是否齐备。

每天合并 main 前跑一次；任何一项 FAIL 都不要提 PR。
"""
import glob
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONTRACT = os.path.join(ROOT, "api-contract.md")

text = open(CONTRACT, encoding="utf-8").read()
errors = []


def check(name, cond, detail=""):
    if cond:
        print("[PASS] " + name)
    else:
        print("[FAIL] " + name + ("  -> " + detail if detail else ""))
        errors.append(name)


def read(rel):
    return open(os.path.join(ROOT, rel), encoding="utf-8").read()


# ---------- 1. 端点表 ↔ Java 注解 ----------
contract_eps = set()
for line in text.splitlines():
    if re.match(r"^\|\s*C-\d\d\s*\|", line):
        p = [x.strip() for x in line.strip().strip("|").split("|")]
        contract_eps.add((p[1], p[2].strip("`")))

ann_map = {"GetMapping": "GET", "PostMapping": "POST",
           "PatchMapping": "PATCH", "DeleteMapping": "DELETE"}
java_eps = set()
for f in glob.glob(os.path.join(ROOT, "src/main/java/**/*.java"), recursive=True):
    s = open(f, encoding="utf-8").read()
    for ann, path in re.findall(r'@(GetMapping|PostMapping|PatchMapping|DeleteMapping)\("([^"]+)"\)', s):
        java_eps.add((ann_map[ann], path))

check("契约 §4 恰好 18 条端点", len(contract_eps) == 18, "实际 %d 条" % len(contract_eps))
check("Java 注解恰好 18 条端点", len(java_eps) == 18, "实际 %d 条" % len(java_eps))
missing = sorted(contract_eps - java_eps)
extra = sorted(java_eps - contract_eps)
check("端点路径逐条一致（契约 ↔ 代码）", not missing and not extra,
      "契约有但代码缺: %s ; 代码有但契约缺: %s" % (missing, extra))

# ---------- 2. 错误码 ↔ ErrorCode 枚举 ----------
sec16 = text.split("### 1.6 错误码表", 1)[1].split("\n---", 1)[0]
doc_codes = set(re.findall(r"^\|\s*`([A-Z][A-Z_]*)`\s*\|", sec16, re.M))
java_codes = set(re.findall(r'^\s*([A-Z][A-Z_]*)\("',
                            read("src/main/java/com/resort/shared/ErrorCode.java"), re.M))
check("错误码逐字一致（§1.6 ↔ ErrorCode）", doc_codes and doc_codes == java_codes,
      "文档 %d 个 / 代码 %d 个；差异 %s" % (len(doc_codes), len(java_codes),
                                        sorted(doc_codes ^ java_codes)))

# ---------- 3. 九张表字段 ↔ schema.sql ----------
sec2 = text.split("## 2. 数据模型", 1)[1].split("## 3.", 1)[0]
block = re.search(r"```\n(.*?)\n```", sec2, re.S).group(1)
block = re.sub(r"--.*", "", block).replace("\n", " ")
doc_tables = {}
for name, cols in re.findall(r"(\w+)\(([^)]*)\)", block):
    names = set()
    for c in cols.split(","):
        m = re.match(r"\s*(\w+)", c)
        if m:
            names.add(m.group(1))
    doc_tables[name] = names

sql = read("sql/schema.sql")
sql_tables = {}
skip = {"PRIMARY", "FOREIGN", "UNIQUE", "CONSTRAINT", "CHECK", "OR", "CREATE"}
for name, body in re.findall(r"CREATE TABLE IF NOT EXISTS (\w+)\s*\((.*?)\);", sql, re.S):
    cols = set()
    for line in body.splitlines():
        line = line.strip()
        if not line or line.startswith("--"):
            continue
        words = re.match(r"(\w+)", line)
        if not words or words.group(1).upper() in skip:
            continue
        cols.add(words.group(1))
    sql_tables[name] = cols

check("表数量一致（契约 9 张 ↔ DDL）", len(doc_tables) == 9 and set(doc_tables) == set(sql_tables),
      "契约 %s / DDL %s" % (sorted(doc_tables), sorted(sql_tables)))
col_diffs = []
for t in sorted(set(doc_tables) & set(sql_tables)):
    if doc_tables[t] != sql_tables[t]:
        col_diffs.append("%s: %s" % (t, sorted(doc_tables[t] ^ sql_tables[t])))
check("每张表字段逐字一致", not col_diffs, "; ".join(col_diffs))

# ---------- 4. §5 JSON 样例 key ↔ StubFixtures row(...) key ----------
sec5 = text.split("## 5. 成功样例 S1", 1)[1].split("## 6.", 1)[0]
samples = {}
for m in re.finditer(r"#### (C-\d\d) · [^\n]*\n\n```json\n(.*?)\n```", sec5, re.S):
    data = json.loads(m.group(2))["data"]
    keys = set(data[0].keys()) if isinstance(data, list) else set(data.keys())
    samples[m.group(1)] = keys

stub = read("src/main/java/com/resort/web/StubFixtures.java")
cases = {}
for m in re.finditer(r'case "(C-\d\d)":\s*return (.*?);', stub, re.S):
    cases[m.group(1)] = set(re.findall(r'"([^"]*)"', m.group(2)))

check("§5 恰好 18 份成功样例", len(samples) == 18, "实际 %d 份" % len(samples))
check("StubFixtures 恰好 18 个 case", len(cases) == 18, "实际 %d 个" % len(cases))
key_diffs = []
for cid in sorted(set(samples) & set(cases)):
    absent = samples[cid] - cases[cid]
    if absent:
        key_diffs.append("%s 缺 %s" % (cid, sorted(absent)))
check("每份样例的 data key 都在 StubFixtures 里", not key_diffs, "; ".join(key_diffs))

# ---------- 5. 其它冻结项 ----------
check("S1 / S2 / S3 三份 envelope 样例齐备",
      all(k in text for k in ("**S1 · 成功有数据**", "**S2 · 成功但空**", "**S3 · 业务失败**")))
check("契约版本号存在", bool(re.search(r"\*\*Version \d+\.\d+\.\d+", text)))
seed = read("sql/seed.sql")
check("seed 冻结（会员 id=1 / 订单号 / 提醒日期）",
      "(1, 'rose@example.com'" in seed and "R20261118001" in seed and "2026-11-30" in seed)
check("空壳调试参数在契约里写明", "?empty=true" in text and "?fail=" in text)

print()
if errors:
    print("FAILED %d 项：%s" % (len(errors), ", ".join(errors)))
    sys.exit(1)
print("ALL CHECKS PASSED —— 契约 ↔ 代码 ↔ SQL 一致，可以提 PR。")
