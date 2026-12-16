"""Read-only operational diagnostics. Thresholds are local review triggers, not industry norms."""
import os
import json
from pathlib import Path
from retrieval import hybrid

POLICIES = {
    "attendance": ("预约履约与候补", "非取消预约开始满20分钟后判定未签到，候补在开始前5分钟截止。"
                   "核对高峰时段未签到与候补转化，先试点提醒，再比较同星期同时间段的未签到率。"
                   "签到估计时长不能证明现场实际在座。"),
    "circulation": ("借还与库存", "预留48小时，取书后借期30天，可按规则续借14天。"
                    "逾期归还率使用已归还且超过最终到期时间的数量除以归还量。核对到期提醒和归还流程。"),
    "activity": ("读者活跃度", "活跃人数按实际借阅或签到的用户去重。核对开放天数、考试周和节假日后再比较。"),
    "demand": ("馆藏需求", "借阅量按实际取书计。结合借阅人数、热门书目和可借库存核实需求，借阅次数不能代表未满足需求。")
}


def diagnose(report, question):
    evidence = report.get("evidence", {})
    findings, topics = [], set()
    minimum = max(1, int(os.getenv("LIBFLOW_MIN_SAMPLE", "20")))

    def add(topic, title, detail, refs, action, review):
        topics.add(topic)
        findings.append(dict(title=title, detail=detail, evidenceRefs=refs, action=action, review=review,
                             source=topic))

    def value(key):
        return evidence.get(key, {}).get("value")

    for key, count_key, name, topic, threshold, action in [
        ("space.noShowRate", "space.eligible", "未签到率", "attendance",
         float(os.getenv("LIBFLOW_MISSED_PCT", "10")), "按区域和开始时段核对签到提醒送达情况。"),
        ("book.lateReturnRate", "book.returnCount", "逾期归还率", "circulation",
         float(os.getenv("LIBFLOW_LATE_PCT", "8")), "核查到期提醒与续借申请记录，区分迟还与当前逾期。")
    ]:
        if key not in evidence or count_key not in evidence:
            continue
        n, rate = value(count_key), value(key)
        if rate is None or n is None or n < minimum:
            add(topic, name + "样本不足", f"分母为 {n or 0}，低于判断所需的 {minimum} 条。",
                [key, count_key], "扩大观察区间，暂缓预警。", "累计足量样本后重新计算。")
            continue
        previous = evidence[key].get("previous")
        delta = ""
        if previous is not None and (evidence[count_key].get("previous") or 0) >= minimum:
            delta = f"较前一等长周期变化 {rate-previous:+.1f} 个百分点。"
        alert = rate >= threshold
        add(topic, name + ("达到复核阈值" if alert else "低于复核阈值"),
            f"{rate:g}%（分母 {n}，本地复核阈值 {threshold:g}%）。{delta}", [key, count_key],
            action if alert else "继续按相同口径观察。", f"两周后对比同星期的{name}和样本量，记录假期及开放安排变化。")

    for key, topic in [("users.active", "activity"), ("book.borrowCount", "demand")]:
        metric = evidence.get(key, {})
        current, previous = metric.get("value"), metric.get("previous")
        if current is None or previous is None:
            continue
        detail = f"本期 {current}，上期 {previous}。"
        if previous >= minimum:
            detail += f"变化 {(current-previous)/previous:+.1%}。"
        else:
            detail += "基期量较小，仅展示原始数量。"
        add(topic, metric.get("label", key) + "环比", detail, [key],
            POLICIES[topic][1], "对照下一等长周期的数量和开放天数，复核趋势。")

    for prefix, label in [("space.areas:", "区域"), ("space.hours:", "时段")]:
        rows = [(k, r) for k, r in evidence.items() if k.startswith(prefix)
                and r.get("eligible", 0) >= minimum and r.get("noShowRate") is not None]
        if not rows:
            continue
        ref, worst = max(rows, key=lambda row: row[1]["noShowRate"])
        peers = [(k, r) for k, r in rows if r.get("kind") == worst.get("kind") and k != ref]
        detail = f"{worst['label']} 未签到 {worst['missed']}/{worst['eligible']}，占 {worst['noShowRate']:g}%。"
        if peers:
            avg = 100*sum(r["missed"] for _, r in peers)/sum(r["eligible"] for _, r in peers)
            detail += f"其他同类达样本量的{label}加权均值为 {avg:.1f}%。"
        title = label + "未签到情况"
        if peers and worst["noShowRate"] > max(r["noShowRate"] for _, r in peers):
            title = label + "未签到率较高的样本"
        elif not peers:
            detail += "暂无其他同类样本满足对比条件。"
        add("attendance", title, detail, [ref] + [k for k, _ in peers],
            "抽查提醒、临时闭馆和签到记录，核实差异来源。", "对比试点前后相同时段及未试点区域。")
    if value("space.waitTotal"):
        add("attendance", "候补转化", f"按候补开始时刻统计，{value('space.waitTotal')} 次申请中有 "
            f"{value('space.waitSuccess')} 次已分配。", ["space.waitTotal", "space.waitSuccess"],
            "核实未签到释放后是否有其他读者再次预约，现有汇总无法证明空置原因。", "试点后对比候补转化率和释放后的再次预约量。")
    sources = {key: pair for key, pair in POLICIES.items() if key in topics}
    return findings, sources


GUIDES = [
    ("attendance", "候补与空座", "核对预约开始前五分钟的候补截止记录，与开始后二十分钟的未签到释放记录。追查是否二次分配，不能据此推断现场空置。"),
    ("attendance", "签到异常", "分时段核对签到设备故障和临时闭馆，再对照同楼层其他时段的未签到率。"),
    ("attendance", "空间供需", "按座位和研讨间分别比较计划覆盖率、开放时长与估算使用时长，排查低开放时长对比例的影响。"),
    ("circulation", "逾期处理", "抽查归还登记时间与最终应还时间。剔除尚未归还的记录，单独列出当前逾期量。"),
    ("circulation", "取还流程", "申请预留后须取书才开始计算借期，归还验收与重新上架分开核实。"),
    ("activity", "用户交叉分析", "活跃人群取并集，同时借阅和签到的人群取交集。分母不同的比例不能直接相减。"),
    ("demand", "分类调配", "检查热门书目的库存和取书人数，连续多个周期记录缺货和候补情况后再评估增购。"),
]


def retrieve_guidance(question, sources):
    guides = [g for g in GUIDES if g[0] in sources]
    path = os.getenv("LIBFLOW_CASES_FILE")
    if path:
        # Only explicitly approved, de-identified operational cases may enter model context.
        with Path(path).open(encoding="utf8") as stream:
            for case in json.load(stream):
                if case.get("approved") is True and case.get("topic") in sources:
                    guides.append((case["topic"], case["title"][:80], case["lesson"][:500]))
    if not guides:
        return []
    indices, _ = hybrid([title + " " + body for _, title, body in guides], [question], 2)
    return [dict(source=guides[i][0], title=guides[i][1], guidance=guides[i][2]) for i in indices]
