// Amazfit GTR 3 Pro (480x480 Round AMOLED) Dedicated AI Voice Call UI

const { messageBuilder } = getApp()._options.globalData

const COLORS = {
  BG: 0x060a14,
  CARD: 0x111a2e,
  CYAN: 0x38bdf8,
  GREEN: 0x22c55e,
  RED: 0xef4444,
  PURPLE: 0xa855f7,
  AMBER: 0xf59e0b,
  MUTED: 0x94a3b8,
  WHITE: 0xffffff,
  RING_IDLE: 0x1e293b
}

Page({
  state: {
    active: false,
    callState: 'IDLE',
    provider: 'Gemini Live',
    transcript: '點擊下方按鈕，直接對著手錶說出你的問題',
    pollTimer: null,
    animTimer: null,
    animAngle: 0,
    widgets: {}
  },

  build() {
    // Keep GTR 3 Pro screen awake during AI conversation (up to 10 mins)
    try {
      hmSetting.setBrightScreen(600)
    } catch (e) {}

    // Full black AMOLED background
    hmUI.createWidget(hmUI.widget.FILL_RECT, {
      x: 0,
      y: 0,
      w: 480,
      h: 480,
      color: COLORS.BG
    })

    // Top AI Provider Switcher Pill
    this.state.widgets.providerBtn = hmUI.createWidget(hmUI.widget.BUTTON, {
      x: 115,
      y: 42,
      w: 250,
      h: 50,
      radius: 25,
      normal_color: COLORS.CARD,
      press_color: 0x1e293b,
      color: COLORS.CYAN,
      text_size: 22,
      text: '✦ Gemini Live',
      click_func: () => {
        this.vibrateShort()
        this.sendCommand('SWITCH_PROVIDER')
      }
    })

    // Animated outer halo arc around status indicator
    this.state.widgets.haloArc = hmUI.createWidget(hmUI.widget.ARC, {
      x: 175,
      y: 108,
      w: 130,
      h: 130,
      start_angle: 0,
      end_angle: 110,
      line_width: 8,
      color: COLORS.RING_IDLE
    })

    // Inner glowing status dot
    this.state.widgets.statusDot = hmUI.createWidget(hmUI.widget.CIRCLE, {
      center_x: 240,
      center_y: 173,
      radius: 42,
      color: COLORS.CARD
    })

    // Status label inside / below ring
    this.state.widgets.statusText = hmUI.createWidget(hmUI.widget.TEXT, {
      x: 60,
      y: 155,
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
      y: 248,
      w: 392,
      h: 102,
      radius: 18,
      color: COLORS.CARD
    })

    this.state.widgets.transcriptText = hmUI.createWidget(hmUI.widget.TEXT, {
      x: 58,
      y: 256,
      w: 364,
      h: 86,
      color: 0xe2e8f0,
      text_size: 20,
      align_h: hmUI.align.CENTER_H,
      align_v: hmUI.align.CENTER_V,
      text_style: hmUI.text_style.WRAP,
      text: this.state.transcript
    })

    // Big Circular Call / Hangup Button at Bottom
    this.state.widgets.callBtn = hmUI.createWidget(hmUI.widget.BUTTON, {
      x: 140,
      y: 366,
      w: 200,
      h: 76,
      radius: 38,
      normal_color: COLORS.GREEN,
      press_color: 0x16a34a,
      color: COLORS.WHITE,
      text_size: 26,
      text: '開始對話',
      click_func: () => {
        this.vibrateShort()
        this.sendCommand(this.state.active ? 'STOP_CALL' : 'START_CALL')
      }
    })

    // Initial status sync + polling loop + orb animation
    this.sendCommand('GET_STATUS')
    this.startTimers()
  },

  startTimers() {
    if (typeof timer === 'undefined') return

    // Poll Android WatchAI status every 1.2s
    this.state.pollTimer = timer.createTimer(1200, 1200, () => {
      this.sendCommand('GET_STATUS')
    })

    // Smooth rotating glow arc when active
    this.state.animTimer = timer.createTimer(120, 120, () => {
      if (!this.state.active) return
      this.state.animAngle = (this.state.animAngle + 24) % 360
      this.state.widgets.haloArc.setProperty(hmUI.prop.MORE, {
        start_angle: this.state.animAngle,
        end_angle: this.state.animAngle + 120
      })
    })
  },

  sendCommand(method) {
    messageBuilder
      .request({ method }, { timeout: 5000 })
      .then((res) => {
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
  },

  applyStatus(res) {
    const stateCode = res.state || 'IDLE'
    const isActive = Boolean(res.active)
    const provider = res.provider || 'Gemini Live'
    const label = res.label || (isActive ? '通話中' : '待機中')
    const baseTranscript = res.transcript || '對著手錶直接說話即可'
    const transcript = res.watchUpdate
      ? `[手錶有新版 ${res.latestTag || ''}] ${baseTranscript}`
      : baseTranscript

    this.state.active = isActive
    this.state.callState = stateCode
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

    this.state.widgets.providerBtn.setProperty(hmUI.prop.TEXT, `✦ ${provider}`)
    this.state.widgets.statusText.setProperty(hmUI.prop.TEXT, label)
    this.state.widgets.transcriptText.setProperty(hmUI.prop.TEXT, transcript)
    this.state.widgets.haloArc.setProperty(hmUI.prop.COLOR, ringColor)
    this.state.widgets.statusDot.setProperty(hmUI.prop.COLOR, dotColor)

    this.state.widgets.callBtn.setProperty(hmUI.prop.MORE, {
      normal_color: isActive ? COLORS.RED : COLORS.GREEN,
      press_color: isActive ? 0xdc2626 : 0x16a34a,
      text: res.btnText || (isActive ? '掛斷通話' : '開始對話')
    })
  },

  vibrateShort() {
    try {
      const vib = hmSensor.createSensor(hmSensor.id.VIBRATE)
      vib.stop()
      vib.scene = 23
      vib.start()
    } catch (e) {}
  },

  onDestroy() {
    try {
      hmSetting.setBrightScreenCancel()
    } catch (e) {}
    if (typeof timer !== 'undefined') {
      if (this.state.pollTimer) timer.stopTimer(this.state.pollTimer)
      if (this.state.animTimer) timer.stopTimer(this.state.animTimer)
    }
  }
})
