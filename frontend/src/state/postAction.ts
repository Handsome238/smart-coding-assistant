// 相同表单在响应丢失后重试须复用原键。版本或请求内容变化后视作一次新操作。
export function postAction() {
  let key = '',
    body = ''
  return (payload: unknown) => {
    const next = JSON.stringify(payload)
    if (next !== body) {
      body = next
      key = crypto.randomUUID()
    }
    return key
  }
}
