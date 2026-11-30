#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
强智教务系统 —— 第一步：登录并 dump 原始页面，供后续解析用。

用法:
    python3 fetch.py

产物:
    dump/*.html        原始页面（含个人信息，勿外传）
    dump/_report.txt   抓取摘要（逐步追加，方便诊断）

本脚本只负责"把真实页面拿到手"，不做解析。

=========== 关于本站点的两套会话（实测确认）===========
未登录时，本站在不同路径返回三种"出错页面"，可据此判断状态：

  A. /app.do?method=*  → 860B, md5 377298a1…, JS 里 flag='1'
     → 跳 /Logon.do?method=logout            「门户会话」守卫
     注意: 任何 method（含随便编的）都返回同样字节，所以
           「HTTP 200」不能用来判断端点是否存在！

  B. /jsxsd/**         → 860B, md5 3a6f47ea…, JS 里 flag='2'
     → 跳 /jsxsd/xk/LoginToXk?method=exit     「jsxsd 学生端会话」守卫

  C. 不存在的普通路径   → 约 1065B，另一种页面

  也就是说门户会话（/Logon.do）和 jsxsd 会话（/jsxsd/xk/LoginToXk）
  是相互独立的；拿到门户会话后，可能还要补建 jsxsd 会话才能读到课表。
"""
import os
import re
import sys
import base64
import pathlib
import urllib.parse
import urllib.request
import http.cookiejar

ROOT = pathlib.Path(__file__).resolve().parent
DUMP = ROOT / "dump"

# ---- 守卫指纹（实测）----
GUARD_APP_MD5 = "377298a176cdc61993eec5358b4cb40b"
GUARD_JSXSD_MD5 = "3a6f47eac11ef785d943d5432d13f113"

CANDIDATES = [
    ("xsMain",        "/jsxsd/framework/xsMain.jsp"),
    # 实测确认：学期理论课表（title 即「学期理论课表」）
    ("xskb_list",     "/jsxsd/xskb/xskb_list.do"),
    # 当前周次来源：内含「第14周」
    ("xsMain_new",    "/jsxsd/framework/xsMain_new.jsp"),
]

# 考试安排：页面 JS 把 form action 改成这个（注意没有 .do）
# POST + xnxqid 才有结果；GET 只返回查询表单
EXAM_PATH = "/jsxsd/xsks/xsksap_list"


def load_env(path: pathlib.Path) -> dict:
    env = {}
    if not path.exists():
        return env
    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, _, v = s.partition("=")
        env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def md5(b: bytes) -> str:
    import hashlib
    return hashlib.md5(b).hexdigest()


class Client:
    def __init__(self, base: str):
        self.base = base.rstrip("/")
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(self.jar)
        )
        self.opener.addheaders = [(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/120.0 Safari/537.36",
        )]

    def get_raw(self, path: str, form: dict | None = None, method: str | None = None):
        url = path if path.startswith("http") else self.base + path
        data = urllib.parse.urlencode(form).encode() if form else None
        m = method or ("POST" if data else "GET")
        req = urllib.request.Request(url, data=data, method=m)
        if data:
            req.add_header("Content-Type", "application/x-www-form-urlencoded")
        with self.opener.open(req, timeout=30) as r:
            return r.status, r.geturl(), r.read()

    def get(self, path: str):
        status, url, raw = self.get_raw(path)
        for enc in ("utf-8", "gbk", "gb18030"):
            try:
                return status, url, raw.decode(enc), raw
            except UnicodeDecodeError:
                continue
        return status, url, raw.decode("utf-8", "replace"), raw

    def post(self, path: str, form: dict):
        status, url, raw = self.get_raw(path, form=form)
        for enc in ("utf-8", "gbk", "gb18030"):
            try:
                return status, url, raw.decode(enc), raw
            except UnicodeDecodeError:
                continue
        return status, url, raw.decode("utf-8", "replace"), raw

    def cookie_names(self) -> str:
        return ", ".join(sorted({c.name for c in self.jar}))

    # ---------- 状态判定 ----------
    @staticmethod
    def classify(raw: bytes, body: str) -> str:
        h = md5(raw)
        m = re.search(r"var\s+flag\s*=\s*'(\d)'", body)
        if h == GUARD_APP_MD5 or (m and m.group(1) == "1"):
            return "GUARD_PORTAL"      # 需要门户会话
        if h == GUARD_JSXSD_MD5 or (m and m.group(1) == "2"):
            return "GUARD_JSXSD"       # 需要 jsxsd 会话
        if "userAccount" in body and "Logon.do" in body:
            return "LOGIN_FORM"
        if len(body) < 300:
            return "EMPTY"
        return "CONTENT"               # 看起来是真实内容

    @staticmethod
    def redirect_of(body: str) -> str:
        m = re.search(r'location\.href\s*=\s*["\']([^"\']+)', body)
        return m.group(1) if m else ""

    # ---------- 登录 ----------
    def portal_encode(self, account: str, password: str) -> str:
        """复刻本站登录页 JS（旧强智形态: i<20）。"""
        _, _, raw = self.get_raw("/Logon.do?method=logon&flag=sess",
                                 form={}, method="POST")
        raw = raw.decode("utf-8", "replace").strip()
        if raw == "no" or "#" not in raw:
            raise RuntimeError(f"取 sess 失败: {raw[:200]!r}")
        scode, sxh = raw.split("#")[0], raw.split("#")[1]
        code = f"{account}%%%{password}"
        out, i = [], 0
        for i, ch in enumerate(code):
            if i < 20:
                n = int(sxh[i])
                out.append(ch + scode[:n])
                scode = scode[n:]
            else:
                out.append(code[i:])
                break
        return "".join(out)

    def portal_login(self, account: str, password: str):
        encoded = self.portal_encode(account, password)
        return self.post("/Logon.do?method=logon", {
            "userAccount": account,
            "userPassword": password,
            "encoded": encoded,
        })

    def jsxsd_login(self, account: str, password: str) -> list[str]:
        """门户登录后仍被 jsxsd 守卫拦时，尝试补建 jsxsd 会话。

        这里故意多试几种 encoded 形态，因为本站点的 LoginToXk 参数
        尚未验证过（社区资料互相矛盾），试完把结果都记进报告。
        """
        variants = {
            # 旧强智位移算法（和门户登录一致）
            "shift": self.portal_encode(account, password),
            # 正方/强智 jsxsd 常见的 base64 拼接形态
            "b64": f"{_b64(account)}%%%%{_b64(password)}",
            "b64_5": f"{_b64(account)}%%%%%{_b64(password)}%%%%%IA==",
        }
        results = []
        for name, enc in variants.items():
            try:
                status, url, body, raw = self.post("/jsxsd/xk/LoginToXk", {
                    "userAccount": account,
                    "userPassword": password,
                    "encoded": enc,
                })
            except Exception as e:                       # noqa: BLE001
                results.append(f"LoginToXk[{name}] 异常: {e}")
                continue
            state = self.classify(raw, body)
            results.append(f"LoginToXk[{name}] -> {status} {len(body)}B {state}")
            if state == "CONTENT":
                results.append(f"LoginToXk[{name}] 成功, cookie: {self.cookie_names()}")
                return results
        return results


def _b64(s: str) -> str:
    return base64.b64encode(s.encode()).decode()


def save(name: str, body: str) -> int:
    DUMP.mkdir(exist_ok=True)
    (DUMP / f"{name}.html").write_text(body, encoding="utf-8")
    return len(body)


def extract_links(html: str) -> list[tuple[str, str]]:
    out = []
    for m in re.finditer(r'href=["\']([^"\']+)["\'][^>]*>\s*([^<]{0,40})', html, re.I):
        href, text = m.group(1), m.group(2).strip()
        by_text = any(k in text for k in ("课表", "考试", "安排", "课程", "成绩"))
        by_href = any(k in href.lower() for k in ("xskb", "ksap", "kscj", "xsks"))
        if by_text or by_href:
            out.append((href, text))
    return out


def main() -> int:
    env = load_env(ROOT / ".env")
    base = env.get("JWXT_BASE", "").strip()
    if not base:
        print("[!] 请在 .env 里设置 JWXT_BASE，例如：")
        print("    JWXT_BASE=https://jwxt.你的学校.edu.cn")
        print("    （不要带结尾斜杠；从登录页地址栏复制即可）")
        return 2
    user, pwd = env.get("JWXT_USER", ""), env.get("JWXT_PASS", "")
    sid = env.get("JWXT_SESSIONID", "")

    cli = Client(base)
    log: list[str] = []

    def rec(s: str):
        print(s)
        log.append(s)

    if sid:
        rec("[*] 使用 .env 里的 JWXT_SESSIONID")
        c = http.cookiejar.Cookie(
            0, "JSESSIONID", sid, None, False, urllib.parse.urlparse(base).hostname, True,
            False, "/", True, False, None, False, None, None, {}, False)
        cli.jar.set_cookie(c)
    elif user and pwd:
        rec(f"[*] 门户登录: {user}")
        status, url, body, raw = cli.portal_login(user, pwd)
        state = cli.classify(raw, body)
        rec(f"    状态={state} HTTP={status} 长度={len(body)} 跳转={cli.redirect_of(body)}")
        rec(f"    cookie: {cli.cookie_names()}")
        save("_portal_login_response", body)
        if state in ("GUARD_PORTAL", "LOGIN_FORM"):
            rec("[!] 门户登录失败 —— 密码可能不对，或触发了验证码。")
            rec("    （本站登录表单无验证码字段，连续失败后才可能弹）")
            (DUMP / "_report.txt").write_text("\n".join(log), encoding="utf-8")
            return 1
    else:
        rec("[!] .env 里既没有 JWXT_USER/JWXT_PASS，也没有 JWXT_SESSIONID")
        rec("    请先填写 .env 再运行。")
        return 2

    rec("")
    rec("[*] 探测各页面状态 …")
    results: dict[str, str] = {}
    for name, path in CANDIDATES:
        try:
            status, url, body, raw = cli.get(path)
        except Exception as e:                             # noqa: BLE001
            rec(f"  {name:12s} 异常: {e}")
            continue
        state = cli.classify(raw, body)
        save(name, body)
        rdir = cli.redirect_of(body)
        rec(f"  {name:12s} {status} {len(body):>7d}B {state:12s} {rdir}")
        results[name] = state

    # 若被 jsxsd 守卫拦住，尝试补建会话
    if any(v == "GUARD_JSXSD" for v in results.values()) and user and pwd:
        rec("")
        rec("[*] 被 jsxsd 守卫拦截，尝试补建 jsxsd 会话 …")
        for line in cli.jsxsd_login(user, pwd):
            rec("    " + line)
        rec("")
        rec("[*] 补建后重探 …")
        for name, path in CANDIDATES:
            status, url, body, raw = cli.get(path)
            state = cli.classify(raw, body)
            save(name, body)
            rec(f"  {name:12s} {status} {len(body):>7d}B {state:12s} {cli.redirect_of(body)}")
            results[name] = state

    # 从工作台 / 登录响应里找真实入口
    for probe in ("xsMain", "_portal_login_response"):
        f = DUMP / f"{probe}.html"
        if not f.exists():
            continue
        html = f.read_text(encoding="utf-8", errors="replace")
        links = extract_links(html)
        if links:
            rec("")
            rec(f"[*] {probe} 里发现的入口 ({len(links)} 个):")
            for href, text in links[:40]:
                rec(f"    {text[:26]:26s} -> {href}")

    # ---- 考试安排（POST，需先知道学期）----
    term = ""
    xskb = DUMP / "xskb_list.html"
    if xskb.exists():
        mm = re.search(r'<option[^>]*value="([\d]{4}-[\d]{4}-[\d])"[^>]*selected',
                       xskb.read_text(encoding="utf-8", errors="replace"))
        if mm:
            term = mm.group(1)
    term = env.get("JWXT_TERM") or term
    if term:
        rec("")
        rec(f"[*] 考试安排查询 (学期={term}) POST {EXAM_PATH}")
        try:
            status, url, body, raw = cli.post(EXAM_PATH, {
                "xnxqid": term, "xqlbmc": "", "kc": "", "ksjs": "", "jkls": "",
            })
            save("exam_list", body)
            n = len(re.findall(r"<tr[^>]*>", body))
            rec(f"  {status} {len(body)}B state={cli.classify(raw, body)} tr={n}")
            results["exam_list"] = cli.classify(raw, body)
        except Exception as e:                                  # noqa: BLE001
            rec(f"  失败: {e}")
    else:
        rec("[!] 没找到学期，跳过考试安排；可在 .env 里填 JWXT_TERM")

    DUMP.mkdir(exist_ok=True)
    (DUMP / "_report.txt").write_text("\n".join(log), encoding="utf-8")

    ok = [k for k, v in results.items() if v == "CONTENT"]
    if ok:
        rec(f"[✓] 拿到真实内容: {', '.join(ok)}")
        rec(f"    产物在 {DUMP}")
        return 0
    rec(f"[!] 没有拿到真实内容，产物在 {DUMP}，看 _report.txt 诊断")
    return 1


if __name__ == "__main__":
    sys.exit(main())
