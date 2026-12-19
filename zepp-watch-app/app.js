import { MessageBuilder } from './shared/message'

const appId = 1099881
const messageBuilder = new MessageBuilder({ appId })

App({
  globalData: {
    messageBuilder
  },
  onCreate() {
    messageBuilder.connect()
  },
  onDestroy() {
    messageBuilder.disConnect()
  }
})
