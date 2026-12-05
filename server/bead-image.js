const jpegPrefix = 'data:image/jpeg;base64,'
const imageError = (code, message) => Object.assign(new Error(message), { code })
const pairPrompt = /一[对對].*(?:猫|貓|哈基米|搭档|头像|頭像|角色)|[两兩][只隻位人]|[双雙]人|情侣|情侶|\bcp\s*(?:头像|頭像)/i

function mime(bytes) {
  if (bytes.subarray(0, 3).equals(Buffer.from([0xff, 0xd8, 0xff]))) return 'image/jpeg'
  if (bytes.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]))) return 'image/png'
  if (bytes.toString('ascii', 0, 4) === 'RIFF' && bytes.toString('ascii', 8, 12) === 'WEBP') return 'image/webp'
  return null
}

export function readBeadImageRequest(data) {
  const prompt = typeof data.prompt === 'string' ? data.prompt.trim() : ''
  if (!prompt.length || prompt.length > 320) throw imageError(400, '请输入 320 字以内的图片描述。')
  const reference = data.reference
  if (reference !== undefined) {
    if (typeof reference !== 'string' || !reference.startsWith(jpegPrefix) || reference.length > 1024 * 1024) {
      throw imageError(400, '无法读取参考照片，请换一张照片。')
    }
    const encoded = reference.slice(jpegPrefix.length)
    if (!/^[A-Za-z0-9+/]+={0,2}$/.test(encoded) || mime(Buffer.from(encoded, 'base64')) !== 'image/jpeg') {
      throw imageError(400, '无法读取参考照片，请换一张照片。')
    }
  }
  if (data.layout === 'board') return { prompt, reference, pair: false, layout: 'board' }
  return { prompt, reference, pair: data.pair === true || pairPrompt.test(prompt) }
}

export function miniMaxBeadImage(key, region, fetchImage = fetch) {
  const origin = region === 'cn' ? 'https://api.minimax.cn' : 'https://api.minimax.io'
  return async ({ prompt, reference, pair, layout }, signal) => {
    const composition = pair
      ? '画面是横向的两张独立头像。左半张和右半张各居中画一个同样大小的角色，分别完整显示头部、耳朵和帽檐。中间留出约一成画宽的纯色空白，两半都能单独裁成方形头像。'
      : layout === 'board'
        ? '构图是用于一整张 96×96 拼豆板的方形图案。所有角色组成一个紧凑画面，主体完整居中，四周保留纯色空白。'
        : '主体完整居中，四周留足纯色空白。'
    const body = {
      model: 'image-01', n: 1, response_format: 'base64',
      width: pair ? 1024 : 768, height: pair ? 512 : 768,
      prompt: `将以下描述画成可转换为拼豆的可爱 Q 版 8-bit 像素画。画得像复古游戏里的像素角色：大头、小身体、圆脸、豆豆眼和少量腮红。使用清晰的方形像素、整块纯色、约 6–8 种颜色、一格深色轮廓，保持约 32×32 格仍能认出每个角色。${composition}整体使用平面的纯色像素图和统一浅色背景。\n画面内容：${prompt}`
    }
    if (reference) body.subject_reference = [{ type: 'character', image_file: reference }]
    const response = await fetchImage(origin + '/v1/image_generation', {
      method: 'POST', redirect: 'error', signal,
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + key }, body: JSON.stringify(body)
    }).catch(() => { throw imageError(502, '暂时无法连接 MiniMax，请稍后再试。') })
    const result = await response.json().catch(() => null)
    const status = result?.base_resp?.status_code
    if (response.status === 429 || status === 1002) throw imageError(429, 'MiniMax 正忙，请稍后再试。')
    if (status === 1026 || Number(result?.metadata?.failed_count) > 0) throw imageError(422, '这次生图没有返回作品，请调整图片描述或更换参考照片。')
    if (!response.ok || status !== 0) throw imageError(502, 'MiniMax 生图暂不可用，请稍后再试。')
    const encoded = result.data?.image_base64?.[0]
    if (typeof encoded !== 'string' || encoded.length > 8 * 1024 * 1024) throw imageError(502, 'MiniMax 没有返回可用的图片。')
    const bytes = Buffer.from(encoded, 'base64')
    const type = mime(bytes)
    if (!type) throw imageError(502, 'MiniMax 返回的图片格式无法读取。')
    return { bytes, type }
  }
}
