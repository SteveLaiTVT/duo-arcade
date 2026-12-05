import assert from 'node:assert/strict'
import { once } from 'node:events'
import test from 'node:test'
import { configureBeadImage, miniMaxBeadImage, openAIBeadImage, readBeadImageRequest } from '../server/bead-image.js'
import { makeArcade } from '../server/index.js'

test('文字里描述一对草帽猫时选择双头像构图', () => {
  assert.equal(readBeadImageRequest({ prompt: '一对戴草帽的哈基米' }).pair, true)
  assert.equal(readBeadImageRequest({ prompt: '一只橘猫，有一对细长耳朵' }).pair, false)
})

test('96 格手机豆板把一对角色生成在同一张方形参考图', async () => {
  const image = Buffer.from([0xff, 0xd8, 0xff])
  const generate = miniMaxBeadImage('test-key', 'cn', async (url, options) => {
    const body = JSON.parse(options.body)
    assert.deepEqual([body.width, body.height], [768, 768])
    assert.match(body.prompt, /一整张 96×96 拼豆板/)
    assert.match(body.prompt, /避免抖动纹理、颗粒、孤立像素/)
    return Response.json({ data: { image_base64: [image.toString('base64')] }, base_resp: { status_code: 0 } })
  })
  const input = readBeadImageRequest({ prompt: '一对戴草帽的小猫', layout: 'board' })
  const result = await generate(input)
  assert.deepEqual(result.bytes, image)
})

test('生图优先选择 OpenAI，并支持显式指定 MiniMax', () => {
  const env = { OPENAI_API_KEY: 'test-openai', MINIMAX_API_KEY: 'test-minimax' }
  assert.equal(configureBeadImage(env).beadImageProvider, 'openai')
  assert.equal(configureBeadImage({ ...env, BEADS_IMAGE_PROVIDER: 'minimax' }).beadImageProvider, 'minimax')
  assert.equal(configureBeadImage({ MINIMAX_API_KEY: 'test-minimax' }).beadImageProvider, 'minimax')
  assert.deepEqual(configureBeadImage({ BEADS_IMAGE_PROVIDER: 'openai', MINIMAX_API_KEY: 'test-minimax' }), {})
})

test('MiniMax 生图复用双人口令并将参考照片和生成图正确传给两端', async t => {
  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jQioAAAAASUVORK5CYII=', 'base64')
  const reference = 'data:image/jpeg;base64,/9j/2Q=='
  let calls = 0
  const generateBeadImage = miniMaxBeadImage('test-key', 'cn', async (url, options) => {
    calls++
    assert.equal(url, 'https://api.minimax.cn/v1/image_generation')
    assert.equal(options.headers.Authorization, 'Bearer test-key')
    const body = JSON.parse(options.body)
    assert.equal(body.model, 'image-01')
    assert.equal(body.response_format, 'base64')
    assert.deepEqual([body.width, body.height], [1024, 512])
    assert.match(body.prompt, /可转换为拼豆.*橘猫/s)
    assert.match(body.prompt, /可爱 Q 版 8-bit 像素画/)
    assert.match(body.prompt, /中间留出约一成画宽的纯色空白/)
    assert.deepEqual(body.subject_reference, [{ type: 'character', image_file: reference }])
    return Response.json({ data: { image_base64: [png.toString('base64')] }, base_resp: { status_code: 0 } })
  })
  const arcade = makeArcade({ password: 'duo-test', generateBeadImage, beadImageProvider: 'minimax' })
  arcade.server.listen(0, '127.0.0.1')
  t.after(() => arcade.close())
  await once(arcade.server, 'listening')
  const base = 'http://127.0.0.1:' + arcade.server.address().port
  const post = data => fetch(base + '/api/beads/generate', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data)
  })
  assert.deepEqual(await (await fetch(base + '/api/config')).json(), { locked: true, beadsAI: true, beadsImageProvider: 'minimax' })
  assert.equal((await post({ prompt: '橘猫', password: 'wrong' })).status, 403)
  assert.equal((await post({ prompt: '橘猫', password: 'duo-test', reference: 'https://example.com/photo.jpg' })).status, 400)
  assert.equal(calls, 0)
  const response = await post({ prompt: '橘猫', password: 'duo-test', reference, pair: true })
  assert.equal(response.status, 200)
  assert.equal(response.headers.get('content-type'), 'image/png')
  assert.deepEqual(Buffer.from(await response.arrayBuffer()), png)
  assert.equal(calls, 1)
})

test('MiniMax 暂无生成结果时返回可重试的业务错误', async () => {
  const generate = miniMaxBeadImage('test-key', undefined, async () => Response.json({ base_resp: { status_code: 1002 } }))
  await assert.rejects(generate({ prompt: '橘猫' }), { code: 429 })
})

test('OpenAI 用方形图片和适合手机豆板的分块光影生成参考图', async () => {
  const png = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  const generate = openAIBeadImage('test-key', undefined, async (url, options) => {
    assert.equal(url, 'https://api.openai.com/v1/images/generations')
    assert.equal(options.headers.Authorization, 'Bearer test-key')
    assert.equal(options.headers['Content-Type'], 'application/json')
    const body = JSON.parse(options.body)
    assert.equal(body.model, 'gpt-image-2.6-flare')
    assert.equal(body.size, '1024x1024')
    assert.match(body.prompt, /亮面和暗面/)
    assert.match(body.prompt, /96×96 拼豆板/)
    return Response.json({ data: [{ b64_json: png.toString('base64') }] })
  })
  const result = await generate(readBeadImageRequest({ prompt: '一对戴草帽的小猫', layout: 'board' }))
  assert.deepEqual(result, { type: 'image/png', bytes: png })
})

test('OpenAI 使用用户主动选择的 JPEG 作为编辑参考', async () => {
  const jpeg = Buffer.from([0xff, 0xd8, 0xff, 0xd9])
  const generate = openAIBeadImage('test-key', 'gpt-image-2.5-flare', async (url, { body, headers }) => {
    assert.equal(url, 'https://api.openai.com/v1/images/edits')
    assert.equal(headers['Content-Type'], undefined)
    assert.ok(body instanceof FormData)
    assert.equal(body.get('model'), 'gpt-image-2.5-flare')
    assert.equal(body.get('size'), '1536x1024')
    const photo = body.get('image')
    assert.equal(photo.type, 'image/jpeg')
    assert.deepEqual(Buffer.from(await photo.arrayBuffer()), jpeg)
    return Response.json({ data: [{ b64_json: jpeg.toString('base64') }] })
  })
  const result = await generate(readBeadImageRequest({
    prompt: '画成双人像素头像', reference: 'data:image/jpeg;base64,' + jpeg.toString('base64')
  }))
  assert.deepEqual(result, { type: 'image/jpeg', bytes: jpeg })
})
