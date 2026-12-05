#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 fetch.py 抓下来的原始 HTML 解析成 schedule.json（小组件的数据源）。

输入: dump/xskb_list.html   学期理论课表
      dump/exam_list.html   考试安排
      dump/xsMain_new.html  当前周次
输出: schedule.json

课表页面结构（本站实测，强智经典变体）:
      <table id="kbtable">
        <tr> 8 个 <th>: 空 + 星期一..星期日
        <tr> <th>第一大节</th> + 7 个 <td>（星期一..星期日）
        ...
        <tr> <th>备注:</th> + 无课表课程
      每个 <td> 里是成对的 div:
        <div class="kbcontent1">  可见：编号/课名/周次/教室
        <div class="kbcontent">   隐藏(display:none)：多含 分组名称 + 老师
      两者按 index 一一对应；完整字段以 .kbcontent 为准，缺失时回退 .kbcontent1。
"""
import json
import re
import sys
import pathlib
from datetime import date, datetime, timedelta

ROOT = pathlib.Path(__file__).resolve().parent
DUMP = ROOT / "dump"
OUT = ROOT / "schedule.json"

WEEKDAY_CN = ["一", "二", "三", "四", "五", "六", "日"]


# ---------------- 工具 ----------------
def strip_tags(s: str) -> str:
    s = re.sub(r"<br\s*/?>", "\n", s, flags=re.I)
    s = re.sub(r"<[^>]*>", "", s)
    s = s.replace("&nbsp;", " ").replace("&amp;", "&")
    return s


def clean(s: str) -> str:
    return " ".join(s.split())


def parse_weeks(text: str) -> tuple[list[int], str | None]:
    """'1-12(周)' -> (1..12, None)
       '7-10,12-13,15-18(周)' -> ([7,8,9,10,12,13,15,16,17,18], None)
       '11(周)' -> ([11], None)
       '1-16(单周)' / '2-16(双周)' -> 过滤奇偶
    """
    if not text:
        return [], None
    parity = None
    if "单周" in text:
        parity = "odd"
    elif "双周" in text:
        parity = "even"
    weeks: list[int] = []
    for a, b in re.findall(r"(\d+)(?:\s*-\s*(\d+))?", text):
        start = int(a)
        end = int(b) if b else start
        if end < start:
            start, end = end, start
        weeks.extend(range(start, end + 1))
    weeks = sorted(set(weeks))
    if parity == "odd":
        weeks = [w for w in weeks if w % 2 == 1]
    elif parity == "even":
        weeks = [w for w in weeks if w % 2 == 0]
    return weeks, parity


def font_fields(div_html: str) -> dict[str, str]:
    """抽出 <font title='老师'>曹锦纲</font> 这类带 title 的字段。"""
    out: dict[str, str] = {}
    for title, val in re.findall(
        r"<font[^>]*title=['\"]([^'\"]+)['\"][^>]*>(.*?)</font>", div_html, re.S | re.I
    ):
        val = clean(strip_tags(val))
        if val:
            out.setdefault(title, val)
    return out


def plain_lines(div_html: str) -> list[str]:
    """去掉 font 标签（其值由 font_fields 单独取），把 <br> 还原成换行。"""
    s = re.sub(r"<font[^>]*>.*?</font>", "", div_html, flags=re.S | re.I)
    s = re.sub(r"<br\s*/?>", "\n", s, flags=re.I)
    s = re.sub(r"<[^>]*>", "", s)
    s = s.replace("&nbsp;", " ")
    return [x for x in (clean(t) for t in s.split("\n")) if x]


CODE_RE = re.compile(r"^\d{4,}(?:-\d+)?$")


def split_segments(div_html: str) -> list[str]:
    """一个格子里可能塞多门课，用 ≥5 个连字符（或 <hr>）分隔。"""
    parts = re.split(r"-{5,}|<hr[^>]*>", div_html, flags=re.I)
    return [p for p in parts if p.strip()]


def merge_adjacent(courses: list[dict]) -> list[dict]:
    """把「同一门课、相邻大节」合并成一条连堂。

    强智把 4 节连上的实验课拆成两个相邻单元格（如 5-6 和 7-8 都是物理实验），
    直接照搬会显示成重复两条，看起来像卡住了。这里按
    同一天 + 课名/教师/教室/周次全同 + 节次首尾相接 来合并。
    """
    courses.sort(key=lambda c: (c["day"], c["section_from"]))
    out: list[dict] = []
    for c in courses:
        if out:
            prev = out[-1]
            same = (prev["day"] == c["day"]
                    and prev["name"] == c["name"]
                    and prev["teacher"] == c["teacher"]
                    and prev["room"] == c["room"]
                    and prev["weeks_text"] == c["weeks_text"]
                    and c["section_from"] == prev["section_to"] + 1)
            if same:
                prev["section_to"] = c["section_to"]
                prev["big_section"] = prev["big_section"] + "~" + c["big_section"]
                continue
        out.append(c)
    return out


# ---------------- 课表 ----------------
def parse_timetable(html: str) -> tuple[list[dict], list[dict], int]:
    m = re.search(r'<table[^>]*id=["\']kbtable["\'][^>]*>', html, re.I)
    if not m:
        raise SystemExit("[!] 页面里没有 #kbtable —— 课表结构变了或未登录")
    body = html[m.end():]
    # 只取到该 table 结束（用 </table> 截断，避免把后面的表算进来）
    end = body.lower().find("</table>")
    if end > 0:
        body = body[:end]

    rows = re.findall(r"<tr[^>]*>(.*?)</tr>", body, re.S | re.I)
    courses: list[dict] = []
    floating: list[dict] = []
    section_no = 0

    for r in rows:
        th_html = re.search(r"<th[^>]*>(.*?)</th>", r, re.S | re.I)
        th_text = clean(strip_tags(th_html.group(1))) if th_html else ""
        tds = re.findall(r"<td[^>]*>(.*?)</td>", r, re.S | re.I)
        if not tds:
            continue

        # 表头行（星期一..星期日）
        if "星期" in th_text and not re.search(r"大节", th_text):
            continue

        # 备注行：无课表课程
        if th_text.startswith("备注"):
            for td in tds:
                txt = clean(strip_tags(td))
                if txt and txt != "&nbsp;":
                    floating.append({"text": txt})
            continue

        if not re.search(r"大节", th_text):
            continue
        section_no += 1

        for day_idx, td in enumerate(tds[:7]):
            # 优先 kbcontent（含老师），回退 kbcontent1
            divs = re.findall(r'<div[^>]*class="kbcontent"[^>]*>(.*?)</div>',
                              td, re.S | re.I)
            if not divs:
                divs = re.findall(r'<div[^>]*class="kbcontent1"[^>]*>(.*?)</div>',
                                  td, re.S | re.I)
            for dv in divs:
                for seg in split_segments(dv):
                    lines = plain_lines(seg)
                    f = font_fields(seg)
                    if not lines and not f:
                        continue
                    code = lines[0] if lines and CODE_RE.match(lines[0]) else ""
                    name = ""
                    for ln in lines:
                        if ln == code or ln.startswith("("):
                            continue
                        if re.search(r"[\u4e00-\u9fa5A-Za-z]", ln):
                            name = ln
                            break
                    if not name and not f:
                        continue
                    weeks_text = f.get("周次(节次)", "")
                    weeks, parity = parse_weeks(weeks_text)
                    courses.append({
                        "code": code,
                        "name": name,
                        "teacher": f.get("老师", ""),
                        "room": f.get("教室", ""),
                        "group": f.get("分组名称", ""),
                        "day": day_idx + 1,
                        "weekday": f"周{WEEKDAY_CN[day_idx]}",
                        "section_from": section_no * 2 - 1,
                        "section_to": section_no * 2,
                        "big_section": th_text,
                        "weeks_text": weeks_text,
                        "weeks": weeks,
                        "parity": parity,
                    })
    return courses, floating, section_no


# ---------------- 考试 ----------------
def parse_exams(html: str) -> list[dict]:
    exams: list[dict] = []
    for r in re.findall(r"<tr[^>]*>(.*?)</tr>", html, re.S | re.I):
        cells = [clean(strip_tags(c)) for c in
                 re.findall(r"<t[dh][^>]*>(.*?)</t[dh]>", r, re.S | re.I)]
        if not cells or not cells[0].isdigit():
            continue
        cells += [""] * (10 - len(cells))
        exams.append({
            "seq": cells[0], "type": cells[1], "code": cells[2],
            "name": cells[3], "time": cells[4], "room": cells[5],
            "teacher": cells[6], "chief": cells[7],
            "note": cells[8], "seat": cells[9],
        })
    return exams


# ---------------- 当前周 ----------------
def parse_current_week(html: str) -> tuple[int | None, date | None]:
    wk = re.search(r"第\s*(\d{1,2})\s*周", html)
    dt = re.search(r"(\d{4}-\d{2}-\d{2})", html)
    week = int(wk.group(1)) if wk else None
    d = datetime.strptime(dt.group(1), "%Y-%m-%d").date() if dt else None
    return week, d


def monday_of(d: date) -> date:
    return d - timedelta(days=d.weekday())


def main() -> int:
    need = ["xskb_list.html", "exam_list.html", "xsMain_new.html"]
    missing = [n for n in need if not (DUMP / n).exists()]
    if missing:
        print(f"[!] 缺少抓取产物: {missing}\n    先运行 python3 fetch.py")
        return 2

    courses, floating, n_big = parse_timetable(
        (DUMP / "xskb_list.html").read_text(encoding="utf-8", errors="replace"))
    before = len(courses)
    courses = merge_adjacent(courses)
    exams = parse_exams(
        (DUMP / "exam_list.html").read_text(encoding="utf-8", errors="replace"))
    week, d = parse_current_week(
        (DUMP / "xsMain_new.html").read_text(encoding="utf-8", errors="replace"))

    # 学期信息
    term = ""
    mm = re.search(r'<option[^>]*value="([\d]{4}-[\d]{4}-[\d])"[^>]*selected',
                   (DUMP / "xskb_list.html").read_text(encoding="utf-8",
                                                       errors="replace"))
    if mm:
        term = mm.group(1)

    week1_monday = None
    if week and d:
        week1_monday = (monday_of(d) - timedelta(days=(week - 1) * 7)).isoformat()

    max_week = max((w for c in courses for w in c["weeks"]), default=0)

    data = {
        "schema": 1,
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "term": term,
        "current_week_at_fetch": week,
        "fetch_date": d.isoformat() if d else None,
        "week1_monday": week1_monday,
        "total_weeks": max_week,
        "big_sections": n_big,
        "courses": courses,
        "exams": exams,
        "floating_courses": floating,
    }
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")

    print(f"[✓] 写出 {OUT.name}")
    print(f"    学期={term} 抓取时第{week}周 ({d}) 第1周周一={week1_monday}")
    print(f"    课程条目={len(courses)}（合并相邻连堂前 {before}）  考试={len(exams)}  无课表课程={len(floating)}")
    by_day: dict[int, int] = {}
    for c in courses:
        by_day[c["day"]] = by_day.get(c["day"], 0) + 1
    print(f"    按星期分布: " + ", ".join(f"周{k}:{v}" for k, v in sorted(by_day.items())))
    if not courses:
        print("[!] 没解析出课程，检查 HTML 结构")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
