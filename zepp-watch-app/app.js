import './shared/device-polyfill'
import { MessageBuilder } from './shared/message'

App({
  globalData: {
    messageBuilder: null
  },
  onCreate() {
    let appId = 1099881
    try {
      if (hmApp && hmApp.packageInfo) {
        appId = hmApp.packageInfo().appId || 1099881
      }
    } catch (e) {}

    this.globalData.messageBuilder = new MessageBuilder({
      appId
    })
    this.globalData.messageBuilder.connect()
  },
  onDestroy() {
    if (this.globalData.messageBuilder) {
      this.globalData.messageBuilder.disConnect()
    }
  }
})
