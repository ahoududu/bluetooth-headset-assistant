package com.bha.assistant

import android.app.Application
import com.bha.assistant.bluetooth.BluetoothCodecRepository
import com.bha.assistant.data.store.SettingsRepository

/**
 * 全局应用入口，提供单例化的规则持久化仓库与蓝牙编码管理仓库。
 */
class BluetoothHeadsetAssistantApp : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var bluetoothRepository: BluetoothCodecRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        bluetoothRepository = BluetoothCodecRepository(this, settingsRepository)
    }
}
