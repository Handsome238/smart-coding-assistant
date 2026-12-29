"""Build a private, offline human-review worksheet for the current 30 question sources."""
import argparse
from html import escape
import json
from pathlib import Path

from prepare_problem_import import BANK_DIR, prepare_one, read_json, review_digest

HEADER = """<!DOCTYPE html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>精选题库 · 逐题审核</title>
<style>
*{box-sizing:border-box}body{max-width:1040px;margin:auto;padding:24px;background:#f4f6fa;color:#1a2c42;
font:16px/1.65 "Microsoft YaHei",sans-serif}header{position:sticky;top:0;background:#132b43;color:white;
padding:16px 20px;border-radius:10px;display:flex;align-items:center;gap:16px;flex-wrap:wrap}
button,input{font:inherit;padding:6px 10px;border:0;border-radius:6px}
button{background:#71dfca;color:#092739;cursor:pointer}button:disabled{opacity:.5}
details{background:white;border:1px solid #dde4ed;border-radius:10px;margin:12px 0;padding:14px 20px}
summary{font-weight:bold;cursor:pointer}small{color:#48647a}pre{white-space:pre-wrap;overflow-wrap:anywhere;
font:14px/1.6 Consolas,monospace;background:#eff4f8;padding:14px;border-radius:10px}
td,th{padding:8px;text-align:left;border-bottom:1px solid #e2e6ef;overflow-wrap:anywhere}table{width:100%;table-layout:fixed}
label{display:block;margin:14px 0;cursor:pointer}input[type=checkbox]{width:18px;height:18px}
details:has(:checked){border-left:6px solid #078373}h1{margin:5px 0}h3{margin-bottom:6px}
</style><body><h1>精选题库 · 逐题审核</h1>
<p>仅供组内离线使用，包含隐藏用例和参考解。请在公开演示前关闭本页。按题核对题意、约束、入口、参考解、
测试结果和可见性，发现问题请保留未勾选状态。导出文件只记录已核验的题目，不会直接写入数据库。</p>
<header><strong id="count">已确认 0 / 30</strong>
<input id="reviewer" placeholder="填写实际审核人姓名" maxlength="100" aria-label="审核人">
<button id="save" disabled>导出已核验题目</button></header>
<p>审核进度保存在当前浏览器，源文件改动后需重新核对。分批审核时请保留每批导出的记录。</p>"""
FOOTER = """<script>
const boxes=Array.from(document.querySelectorAll('input[type=checkbox]'));
const reviewer=document.getElementById('reviewer'),save=document.getElementById('save');
function update(){
 const n=boxes.filter(b=>b.checked).length;
 document.getElementById('count').textContent='已确认 '+n+' / '+boxes.length;
 save.disabled=!n||!reviewer.value.trim();
}
function restore(){
 for(const b of boxes){
  b.checked=false;
  try{b.checked=localStorage.getItem('review:'+reviewer.value.trim()+':'+b.value)==='yes'}catch{}
 }
 update();
}
reviewer.oninput=restore;
for(const b of boxes)b.onchange=()=>{
 if(!reviewer.value.trim()){b.checked=false;reviewer.focus();alert('请先填写审核人姓名');return}
 try{localStorage.setItem('review:'+reviewer.value.trim()+':'+b.value,b.checked?'yes':'no')}catch{}
 update();
};
save.onclick=()=>{
 const approved=Object.fromEntries(boxes.filter(b=>b.checked).map(b=>[b.id,b.value]));
 const blob=new Blob([JSON.stringify({reviewer:reviewer.value.trim(),approved},null,2)],{type:'application/json'});
 const a=document.createElement('a');a.download='bank-review.json';a.href=URL.createObjectURL(blob);a.click();
 setTimeout(()=>URL.revokeObjectURL(a.href),1000);
};
restore();
</script></body></html>"""


def value(obj):
    return escape(json.dumps(obj, ensure_ascii=False))


def card(key):
    folder = BANK_DIR / key
    payload, _ = prepare_one(folder, 2, "BASIC", False)
    spec = read_json(folder / "problem.json")
    digest = review_digest(folder)
    rows = []
    for case in payload["suite_json"]:
        visible = "公开" if case["visibility"] == "PUBLIC" else "隐藏"
        rows.append(f'<tr><td>{escape(case["caseId"])} · {visible}</td>'
                    f'<td>{value(case["input"])}</td><td>{value(case["expected"])}</td></tr>')
    note = " · 同时核对反例输入范围和参考解" if spec.get("counterexampleStrategy") else ""
    ref = payload["reference_json"]
    return f"""<details><summary>{key}　{escape(spec['title'])}　
    <small>题意 v{payload['problemVersion']} · 测试 v{payload['testVersion']} · {len(rows)} 例{note}</small></summary>
    <p>{escape(spec['statement'])}</p><p>{'<br>'.join(map(escape, spec['constraints']))}</p>
    <pre>{value(spec['entrySpec'])}</pre>
    <h3>固定用例</h3><table><tr><th>编号与可见性</th><th>输入</th><th>期望</th></tr>{''.join(rows)}</table>
    <h3>参考实现</h3><pre>{escape(ref['source'])}</pre>
    <h3>核验说明</h3><pre>{escape(ref['explanation'])}</pre>
    <label><input type="checkbox" id="{key}" value="{digest}"> 我已逐项核对 {key}，确认本版可发布{note}</label>
    </details>"""


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path(".local/bank-review.html"))
    target = parser.parse_args().output
    html = HEADER + "".join(card(f"P{i:03d}") for i in range(1, 31)) + FOOTER
    target.parent.mkdir(exist_ok=True, parents=True)
    target.write_text(html, encoding="utf8")
    print(target.resolve())


if __name__ == "__main__":
    main()
