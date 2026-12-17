package com.plexo.android

import android.app.Application
import com.plexo.android.core.downloader.ParallelDownloadEngine
import com.plexo.android.core.network.DualNetworkController
import com.plexo.android.core.network.NetworkScheduler
import com.plexo.android.core.proxy.LocalBondingProxy
import com.plexo.android.data.preferences.DownloadQueueRepository
import com.plexo.android.data.preferences.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PlexoApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var queueRepository: DownloadQueueRepository
        private set

    lateinit var networkController: DualNetworkController
        private set

    lateinit var scheduler: NetworkScheduler
        private set

    lateinit var proxy: LocalBondingProxy
        private set

    lateinit var downloadEngine: ParallelDownloadEngine
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        queueRepository = DownloadQueueRepository(this)
        scheduler = NetworkScheduler()
        networkController = DualNetworkController(this, appScope)
        proxy = LocalBondingProxy(networkController, scheduler, appScope)
        downloadEngine = ParallelDownloadEngine(
            context = this,
            networkController = networkController,
            scheduler = scheduler,
            scope = appScope
        )
        networkController.startMonitoring()
    }
}
