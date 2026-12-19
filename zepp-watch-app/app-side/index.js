import { MessageBuilder } from '../shared/message'

const BRIDGE_BASE = 'http://127.0.0.1:8765'
const messageBuilder = new MessageBuilder()

async function callAndroidBridge(path, method, bodyObj) {
  try {
    const reqOpts = {
      url: `${BRIDGE_BASE}${path}`,
      method: method || 'GET',
      headers: {
        'Content-Type': 'application/json'
      }
    }
    if (bodyObj) {
      reqOpts.body = JSON.stringify(bodyObj)
    }
    const res = await fetch(reqOpts)
    let data = res.body
    if (typeof data === 'string') {
      try {
        data = JSON.parse(data)
      } catch (e) {
        data = { state: 'ERROR', label: '回應異常', active: false, transcript: data }
      }
    }
    return data || {}
  } catch (err) {
    return {
      state: 'OFFLINE',
      label: '未連上手機 App',
      active: false,
      provider: 'WatchAI',
      transcript: '請先在手機開啟 WatchAI 語音助手'
    }
  }
}

AppSideService({
  onInit() {
    messageBuilder.listen(() => {})

    messageBuilder.on('request', async (ctx) => {
      let payload = {}
      try {
        payload = messageBuilder.buf2Json(ctx.request.payload) || {}
      } catch (e) {
        payload = {}
      }

      let result
      switch (payload.method) {
        case 'START_CALL':
          result = await callAndroidBridge('/start', 'POST')
          break
        case 'STOP_CALL':
          result = await callAndroidBridge('/stop', 'POST')
          break
        case 'TOGGLE_CALL':
          result = await callAndroidBridge('/toggle', 'POST')
          break
        case 'SWITCH_PROVIDER':
          result = await callAndroidBridge('/provider', 'POST', {})
          break
        case 'GET_STATUS':
        default:
          result = await callAndroidBridge('/status', 'GET')
          break
      }

      ctx.response({
        data: { result }
      })
    })
  },
  onRun() {},
  onDestroy() {}
})
