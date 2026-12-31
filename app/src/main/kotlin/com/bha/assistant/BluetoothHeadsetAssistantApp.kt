package com.bha.assistant

import android.app.Application
import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.audio.TestToneGenerator
import com.bha.assistant.bluetooth.BluetoothCodecRepository
import com.bha.assistant.data.store.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 全局应用入口，提供单例化的规则持久化仓库、音效管理器、自测音源发生器与蓝牙编码管理仓库。
 */
class BluetoothHeadsetAssistantApp : Application() {

    internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var audioFxManager: AudioFxManager
        private set

    lateinit var testToneGenerator: TestToneGenerator
        private set

    lateinit var bluetoothRepository: BluetoothCodecRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        audioFxManager = AudioFxManager(this)
        testToneGenerator = TestToneGenerator(this)
        bluetoothRepository = BluetoothCodecRepository(this, settingsRepository, audioFxManager)

        appScope.launch {
            val initialFx = settingsRepository.getAudioFxSettingsSnapshot()
            withContext(Dispatchers.IO) {
                audioFxManager.applySettings(initialFx)
            }
            bluetoothRepository.syncAudioFxAndSpatializerState()
        }
    }
}
