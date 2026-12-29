"""Browser acceptance with real applications and a loopback-only model fixture."""
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import subprocess
import threading
import time
import urllib.request

from playwright.sync_api import sync_playwright
import check_execution as test


PREFIX = """public class Solution {
    public static int solve(int[] nums) {
        int sum = 0, best = nums[0];
        for (int n : nums) {
            sum += n;
            best = Math.max(best, sum);
        }
        return best;
    }
}
"""
WRONG_PREFIX = PREFIX.replace("best = nums[0]", "best = 0")


class Model(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            body = bytearray()
            while True:
                size = int(self.rfile.readline().split(b";", 1)[0], 16)
                if not size:
                    self.rfile.readline()
                    break
                body.extend(self.rfile.read(size))
                self.rfile.read(2)
        else:
            body = self.rfile.read(int(self.headers["Content-Length"]))
        payload = json.loads(body)
        prompt = json.loads(payload["messages"][1]["content"])
        if "statement" in prompt:
            test.check(prompt["entryMode"] == prompt["allowedEntry"]["mode"] == "JAVA_METHOD", "wrong entry")
            spec = dict(mode="JAVA_METHOD", className="Solution", methodName=None,
                        parameters=[dict(name="nums", type="int[]")], returnType="int")
            definition = dict(title=prompt["title"], statement=prompt["statement"], entrySpec=spec,
                              constraints=["1 <= nums.length <= 10", "-100 <= nums[i] <= 100"], constraintsConfirmed=False, constraintSchema=None,
                              inputSchema=dict(type="object", required=["nums"], additionalProperties=False,
                                               properties=dict(nums=dict(type="array", items=dict(type="integer", minimum=-100, maximum=100),
                                                                        minItems=1, maxItems=10))),
                              outputSchema=dict(type="integer"))
            answer = dict(proposedDefinition=definition, ambiguities=[],
                          fieldSources=[dict(field="title", origin="USER_TEXT", quote=prompt["title"])],
                          testSuggestions=[dict(input={"nums": [-2, -3]}, expectedProvided=True, expected=-2)])
        else:
            answer = dict(diagnosis="先检查初始值。", hintLevel=prompt["hintLevel"],
                          hintText="考虑所有元素都为负数时的情况。", sourceRefs=[],
                          evidenceRefs=[e["evidenceId"] for e in prompt.get("evidence", [])[:1]],
                          nextAction=dict(type="NONE", label="继续思考"))
        msg = {"role": "assistant", "content": json.dumps(answer, ensure_ascii=False)}
        data = json.dumps(dict(id="offline", object="chat.completion", created=1, model="offline-fixture",
                               choices=[dict(index=0, message=msg, finish_reason="stop")])).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


@contextmanager
def workspace():
    with ThreadingHTTPServer(("127.0.0.1", 0), Model) as model:
        threading.Thread(target=model.serve_forever, daemon=True).start()
        try:
            with test.services(model.server_port) as (base, solution):
                port = test.port()
                url = f"http://127.0.0.1:{port}/"
                args = ["node", "node_modules/vite/bin/vite.js", "--host", "127.0.0.1", "--strictPort",
                        "--port", str(port)]
                proc = subprocess.Popen(args, cwd=test.ROOT / "frontend", env=dict(os.environ, BACKEND_URL=base))
                try:
                    for _ in range(50):
                        try:
                            with urllib.request.urlopen(url, timeout=2):
                                break
                        except OSError:
                            time.sleep(.2)
                    with sync_playwright() as playwright:
                        browser = playwright.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
                        page = browser.new_page(viewport={"width": 1536, "height": 1050})
                        page.set_default_timeout(12000)
                        page.on("pageerror", lambda error: print("Page error", error))
                        page.goto(url)
                        yield page, url, solution
                        browser.close()
                finally:
                    proc.terminate()
                    proc.wait(timeout=10)
        finally:
            model.shutdown()


def exercise(page, url, solution):
    page.on("dialog", lambda dialog: dialog.accept())
    page.context.grant_permissions(["clipboard-read", "clipboard-write"])

    def click(name):
        page.get_by_role("button", name=name, exact=True).first.click()

    def see(text, timeout=35000):
        page.get_by_text(text, exact=False).first.wait_for(timeout=timeout)

    def submit(source):
        page.evaluate("code => navigator.clipboard.writeText(code)", source)
        page.locator(".monaco-editor .view-line").first.click()
        page.keyboard.press("Control+a")
        page.keyboard.press("Control+v")
        # Wait for the autosaved server revision before binding this submission.
        page.wait_for_timeout(1500)
        click("创建提交")

    page.get_by_placeholder("输入显示名").fill("离线流程检查")
    click("建立匿名档案")
    see("退出并清除本机草稿")
    page.goto(url + "#/free")
    submit(test.MAIN)
    page.locator("label").filter(has_text="stdin · String").locator("textarea").fill("3\n")
    click("保存并校验输入")
    click("运行输入")
    see("本次运行结束，未判题")
    see("标准输出　9")
    print("PASS free-code output and verdict", flush=True)

    page.goto(url + "#/curated")
    page.get_by_text("打开题目", exact=True).first.click()
    see("数组最大值")
    submit(solution)
    click("精选正式测试")
    see("通过精选题库的正式测试", 120000)
    page.locator("label").filter(has_text="nums · int[]").locator("textarea").first.fill("[5,8,-1]")
    click("保存并校验输入")
    click("生成执行回放")
    see("下一步")
    click("下一步")
    see("Solution.solve")
    submit(test.WRONG)
    click("寻找反例")
    see("已确认反例 · WRONG_ANSWER", 50000)
    print("PASS curated suite, JDI, confirmed counterexample", flush=True)

    page.goto(url + "#/custom")
    page.locator("#exercise-title").fill("题库外练习 · 最大前缀和")
    page.locator("#statement").fill("给定长度为 1 到 10 的整数数组 nums，元素在 -100 至 100 之间，返回最大非空前缀和。")
    page.locator("#entry-mode").select_option("JAVA_METHOD")
    click("新建个人练习")
    page.get_by_text("打开练习，整理题意", exact=False).first.click()
    click("提取题意建议")
    see("暂用 solve")
    click("应用到候选定义")
    page.get_by_label("我已核对题意").first.check()
    click("保存题意定义")
    click("采纳建议 1")
    page.get_by_label("我已核对本例").first.check()
    click("确认题意并创建版本")
    click("编写代码")
    submit(WRONG_PREFIX)
    click("我的测试")
    see("与所填期望不符")
    page.get_by_placeholder("哪一步让我漏掉了答案？").fill("为什么全负数出错？")
    click("发送问题")
    see("考虑所有元素都为负数时的情况")
    see("证据来源")
    submit(PREFIX)
    click("我的测试")
    see("通过用户提供的测试用例")
    page.reload()
    click("编写代码")
    page.locator(".monaco-editor .view-line").first.wait_for()
    restored = page.locator(".monaco-editor .view-lines").first.inner_text().replace("\xa0", " ")
    test.check("best = nums[0]" in restored, "stale draft after reload")
    see("通过用户提供的测试用例")
    print("PASS custom exercise: draft, suggestion, error, evidence, correction, reload", flush=True)


if __name__ == "__main__":
    with workspace() as args:
        exercise(*args)
