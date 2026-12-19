// Lightweight Zepp OS 1.0 BLE JSON Messaging Bridge (Device <-> Side Service)
// Works cleanly on Amazfit GTR 3 Pro (Zepp OS 1.0) without heavy external bundlers.

function strToBuf(str) {
  const utf8 = unescape(encodeURIComponent(str))
  const buf = new ArrayBuffer(utf8.length)
  const view = new Uint8Array(buf)
  for (let i = 0; i < utf8.length; i++) {
    view[i] = utf8.charCodeAt(i)
  }
  return buf
}

function bufToStr(buf) {
  const view = new Uint8Array(buf)
  let raw = ''
  for (let i = 0; i < view.length; i++) {
    raw += String.fromCharCode(view[i])
  }
  try {
    return decodeURIComponent(escape(raw))
  } catch (e) {
    return raw
  }
}

export class MessageBuilder {
  constructor(options = {}) {
    this.appId = options.appId || 1099881
    this.isDevice = typeof hmBle !== 'undefined'
    this.pending = {}
    this.reqSeq = 1
    this.requestHandler = null
  }

  connect() {
    if (this.isDevice) {
      hmBle.createConnect((index, data, size) => {
        this._handleIncoming(data, size)
      })
    } else if (typeof messaging !== 'undefined' && messaging.peerSocket) {
      messaging.peerSocket.addListener('message', (payload) => {
        this._handleIncoming(payload, payload ? payload.byteLength : 0)
      })
    }
  }

  disConnect() {
    if (this.isDevice) {
      try {
        hmBle.disConnect()
      } catch (e) {}
    }
  }

  listen() {
    this.connect()
  }

  on(event, cb) {
    if (event === 'request') {
      this.requestHandler = cb
    }
  }

  request(payload, opts = {}) {
    const timeoutMs = opts.timeout || 6000
    const id = this.reqSeq++
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        delete this.pending[id]
        reject(new Error('BLE timeout'))
      }, timeoutMs)

      this.pending[id] = {
        resolve: (data) => {
          clearTimeout(timer)
          resolve(data)
        },
        reject: (err) => {
          clearTimeout(timer)
          reject(err)
        }
      }

      const envelope = JSON.stringify({ t: 'req', id, p: payload })
      this._sendRaw(envelope)
    })
  }

  _sendRaw(str) {
    const buf = strToBuf(str)
    if (this.isDevice) {
      hmBle.send(buf, buf.byteLength)
    } else if (typeof messaging !== 'undefined' && messaging.peerSocket) {
      messaging.peerSocket.send(buf)
    }
  }

  _handleIncoming(data, size) {
    if (!data) return
    let slice = data
    if (data instanceof ArrayBuffer && size && size < data.byteLength) {
      slice = data.slice(0, size)
    }
    const text = bufToStr(slice)
    let msg
    try {
      msg = JSON.parse(text)
    } catch (e) {
      return
    }

    if (msg.t === 'res' && this.pending[msg.id]) {
      const handler = this.pending[msg.id]
      delete this.pending[msg.id]
      handler.resolve(msg.p)
    } else if (msg.t === 'req' && this.requestHandler) {
      const ctx = {
        request: { payload: msg.p },
        response: ({ data: respData }) => {
          const envelope = JSON.stringify({ t: 'res', id: msg.id, p: respData })
          this._sendRaw(envelope)
        }
      }
      this.requestHandler(ctx)
    }
  }
}
