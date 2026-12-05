const jpegPrefix = 'data:image/jpeg;base64,'
const imageError = (code, message) => Object.assign(new Error(message), { code })
const pairPrompt = /一[对對].*(?:猫|貓|哈基米|搭档|头像|頭像|角色)|[两兩][只隻位人]|[双雙]人|情侣|情侶|\bcp\s*(?:头像|頭像)/i

export function configureBeadImage(env) {
  const openAIKey = env.OPENAI_API_KEY?.trim()
  const miniMaxKey = env.MINIMAX_API_KEY?.trim()
  const provider = env.BEADS_IMAGE_PROVIDER?.trim() || (openAIKey ? 'openai' : 'minimax')
  if (provider === 'openai' && openAIKey) {
    return { beadImageProvider: provider, generateBeadImage: openAIBeadImage(openAIKey, env.OPENAI_IMAGE_MODEL?.trim() || undefined) }
  }
  if (provider === 'minimax' && miniMaxKey) {
    return { beadImageProvider: provider, generateBeadImage: miniMaxBeadImage(miniMaxKey, env.MINIMAX_REGION) }
  }
  return {}
}

function generatedImage(encoded, provider) {
  if (typeof encoded !== 'string' || encoded.length > 8 * 1024 * 1024) {
    throw imageError(502, provider + ' 没有返回可用的图片。')
  }
  const bytes = Buffer.from(encoded, 'base64')
  const type = mime(bytes)
  if (!type) throw imageError(502, provider + ' 返回的图片格式无法读取。')
  return { bytes, type }
}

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
      prompt: `将以下描述画成可转换为拼豆的可爱 Q 版 8-bit 像素画。保留复古游戏角色的大头、小身体、圆脸、豆豆眼和腮红。用约 6–8 种纯色绘制大色块，深色轮廓连续，光影各用少量相连的色块表现，保持约 32×32 格仍能认出每个角色。${composition}背景保持统一浅色。眼睛和帽带等细节由相邻的方格组成。避免抖动纹理、颗粒、孤立像素、散落高光、渐变、投影和抗锯齿边。\n画面内容：${prompt}`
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
    return generatedImage(result.data?.image_base64?.[0], 'MiniMax')
  }
}

export function openAIBeadImage(key, model = 'gpt-image-2.6-flare', fetchImage = fetch) {
  return async ({ prompt, reference, pair, layout }, signal) => {
    const composition = pair
      ? '横向构图。左右各一张独立头像，头顶和两侧完整入画，中间留足空白，方便分别裁成方形。'
      : '方形构图。多个角色也组成一个紧凑图案，主体完整，四周留约一成空白。'
    const detail = layout === 'board' ? '造型以 96×96 拼豆板为目标，缩到手机上的小图也能看清眼睛和轮廓。' : ''
    const options = {
      model, size: pair ? '1536x1024' : '1024x1024', quality: 'medium', output_format: 'png',
      prompt: `把这个主题画成可爱 Q 版的手工方格像素画，用在手机版拼豆游戏。画面以约 8–10 种清晰豆色构成，剪影鲜明，像素边缘整齐。光从左上方来，每个材质只用两到三块清楚的亮面和暗面，留出眼睛、嘴巴和表情的对比。避开写实高光、晕染、渐变和密集纹理。背景为纯白，画面里只有主体，没有文字、水印、相框或投影。${composition}${detail}\n主题：${prompt}`
    }
    const headers = { Authorization: 'Bearer ' + key }
    let body
    if (reference) {
      body = new FormData()
      for (const [name, value] of Object.entries(options)) body.set(name, value)
      const photo = Buffer.from(reference.slice(jpegPrefix.length), 'base64')
      body.set('image', new Blob([photo], { type: 'image/jpeg' }), 'reference.jpg')
    } else {
      headers['Content-Type'] = 'application/json'
      body = JSON.stringify(options)
    }
    const response = await fetchImage('https://api.openai.com/v1/images/' + (reference ? 'edits' : 'generations'), {
      method: 'POST', redirect: 'error', signal, headers, body
    }).catch(() => {
      throw imageError(signal?.aborted ? 504 : 502, signal?.aborted
        ? '生图等待超时，请再试一次。' : '暂时无法连接 OpenAI，请稍后再试。')
    })
    const result = await response.json().catch(() => null)
    const error = result?.error?.code
    if (error === 'insufficient_quota' || error === 'billing_hard_limit_reached') {
      throw imageError(503, 'OpenAI 图片额度暂不可用。')
    }
    if (response.status === 429) throw imageError(429, 'OpenAI 生图正忙，请稍后再试。')
    if (response.status === 401 || response.status === 403 || error === 'model_not_found') {
      throw imageError(503, '当前 OpenAI 项目还无法调用这个生图模型。')
    }
    if (error === 'moderation_blocked' || error === 'content_policy_violation') {
      throw imageError(422, '这次生图没有返回作品，请调整图片描述或更换参考照片。')
    }
    if (!response.ok) throw imageError(502, 'OpenAI 生图暂不可用，请稍后再试。')
    return generatedImage(result?.data?.[0]?.b64_json, 'OpenAI')
  }
}
