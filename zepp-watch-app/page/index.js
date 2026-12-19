// Amazfit GTR 3 Pro (Zepp OS 1.0, 480x480 Round AMOLED)
// 100% Zepp OS 1.0 safe widgets (FILL_RECT, CIRCLE, TEXT, BUTTON) - no unsupported ARC widget.

const COLORS = {
  BG: 0x060a14,
  CARD: 0x111a2e,
  CYAN: 0x38bdf8,
  GREEN: 0x22c55e,
  RED: 0xef4444,
  PURPLE: 0xa855f7,
  AMBER: 0xf59e0b,
  WHITE: 0xffffff,
  RING_IDLE: 0x1e293b
}

Page({
  state: {
    active: false,
    provider: 'Gemini Live',
    transcript: '點擊下方按鈕，直接對著手錶說話',
    pollTimer: null,
    widgets: {},
    mb: null
  },

  build() {
    try {
      const app = getApp()
      if (app && app._options && app._options.globalData) {
        this.state.mb = app._options.globalData.messageBuilder
      } else if (app && app.globalData) {
        this.state.mb = app.globalData.messageBuilder
      }
    } catch (e) {}

    try {
      hmSetting.setBrightScreen(300)
    } catch (e) {}

    // Full AMOLED black background
    hmUI.createWidget(hmUI.widget.FILL_RECT, {
      x: 0,
      y: 0,
      w: 480,
      h: 480,
      color: COLORS.BG
    })

    // Top AI Provider Switcher Pill
    this.state.widgets.providerBtn = hmUI.createWidget(hmUI.widget.BUTTON, {
      x: 110,
      y: 44,
      w: 260,
      h: 52,
      radius: 26,
      normal_color: COLORS.CARD,
      press_color: 0x1e293b,
      color: COLORS.CYAN,
      text_size: 22,
      text: 'Gemini Live',
      click_func: () => {
        this.sendCommand('SWITCH_PROVIDER')
      }
    })

    // Outer Status Ring (Zepp OS 1.0 safe CIRCLE)
    this.state.widgets.outerRing = hmUI.createWidget(hmUI.widget.CIRCLE, {
      center_x: 240,
      center_y: 170,
      radius: 58,
      color: COLORS.RING_IDLE
    })

    // Inner Status Core
    this.state.widgets.innerDot = hmUI.createWidget(hmUI.widget.CIRCLE, {
      center_x: 240,
      center_y: 170,
      radius: 48,
      color: COLORS.CARD
    })

    // Status Label
    this.state.widgets.statusText = hmUI.createWidget(hmUI.widget.TEXT, {
      x: 60,
      y: 152,
      w: 360,
      h: 36,
      color: COLORS.WHITE,
      text_size: 24,
      align_h: hmUI.align.CENTER_H,
      align_v: hmUI.align.CENTER_V,
      text: '待機中'
    })

    // Live Subtitle Card
    hmUI.createWidget(hmUI.widget.FILL_RECT, {
      x: 44,
      y: 244,
      w: 392,
      h: 104,
      radius: 18,
      color: COLORS.CARD
    })

    this.state.widgets.transcriptText = hmUI.createWidget(hmUI.widget.TEXT, {
      x: 56,
      y: 252,
      w: 368,
      h: 88,
      color: 0xe2e8f0,
      text_size: 20,
      align_h: hmUI.align.CENTER_H,
      align_v: hmUI.align.CENTER_V,
      text_style: hmUI.text_style.WRAP,
      text: this.state.transcript
    })

    // Bottom Action Button (Zepp OS 1.0 safe: only update TEXT property dynamically)
    this.state.widgets.callBtn = hmUI.createWidget(hmUI.widget.BUTTON, {
      x: 130,
      y: 366,
      w: 220,
      h: 74,
      radius: 37,
      normal_color: COLORS.GREEN,
      press_color: 0x16a34a,
      color: COLORS.WHITE,
      text_size: 26,
      text: '開始對話',
      click_func: () => {
        this.sendCommand(this.state.active ? 'STOP_CALL' : 'START_CALL')
      }
    })

    // Delay first BLE poll slightly so UI renders immediately without blocking
    try {
      this.state.pollTimer = timer.createTimer(800, 1500, () => {
        this.sendCommand('GET_STATUS')
      })
    } catch (e) {}
  },

  sendCommand(method) {
    const mb = this.state.mb
    if (!mb) return
    try {
      mb.request({ method })
        .then((data) => {
          const res = (data && data.result) ? data.result : data
          if (res) this.applyStatus(res)
        })
        .catch(() => {
          this.applyStatus({
            state: 'OFFLINE',
            label: '藍牙未連線',
            active: false,
            provider: this.state.provider,
            transcript: '請確認手機 Zepp App 與 WatchAI 已開啟'
          })
        })
    } catch (e) {}
  },

  applyStatus(res) {
    const stateCode = res.state || 'IDLE'
    const isActive = Boolean(res.active)
    const provider = res.provider || 'Gemini Live'
    const label = res.label || (isActive ? '通話中' : '待機中')
    const transcript = res.transcript || '對著手錶直接說話即可'

    this.state.active = isActive
    this.state.provider = provider
    this.state.transcript = transcript

    let ringColor = typeof res.ringColor === 'number' ? res.ringColor : COLORS.RING_IDLE
    let dotColor = typeof res.dotColor === 'number' ? res.dotColor : COLORS.CARD
    if (typeof res.ringColor !== 'number') {
      if (stateCode === 'LISTENING') {
        ringColor = COLORS.GREEN
        dotColor = 0x064e3b
      } else if (stateCode === 'SPEAKING') {
        ringColor = COLORS.PURPLE
        dotColor = 0x3b0764
      } else if (stateCode === 'CONNECTING') {
        ringColor = COLORS.AMBER
        dotColor = 0x451a03
      } else if (stateCode === 'ERROR' || stateCode === 'OFFLINE') {
        ringColor = COLORS.RED
        dotColor = 0x450a0a
      }
    }

    try {
      this.state.widgets.providerBtn.setProperty(hmUI.prop.TEXT, provider)
      this.state.widgets.statusText.setProperty(hmUI.prop.TEXT, label)
      this.state.widgets.transcriptText.setProperty(hmUI.prop.TEXT, transcript)
      this.state.widgets.outerRing.setProperty(hmUI.prop.COLOR, ringColor)
      this.state.widgets.innerDot.setProperty(hmUI.prop.COLOR, dotColor)
      this.state.widgets.callBtn.setProperty(
        hmUI.prop.TEXT,
        res.btnText || (isActive ? '掛斷通話' : '開始對話')
      )
    } catch (e) {}
  },

  onDestroy() {
    try {
      hmSetting.setBrightScreenCancel()
    } catch (e) {}
    try {
      if (this.state.pollTimer) {
        timer.stopTimer(this.state.pollTimer)
        this.state.pollTimer = null
      }
    } catch (e) {}
  }
})
