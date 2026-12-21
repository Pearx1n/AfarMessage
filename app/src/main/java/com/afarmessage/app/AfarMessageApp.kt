package com.afarmessage.app

import android.app.Application
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.data.StateStore
import com.afarmessage.app.engine.ChannelFailoverRouter
import com.afarmessage.app.service.TaskScheduler

class AfarMessageApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        ConfigRepository.init(this)
        StateStore.init(this)
        ChannelFailoverRouter.initAndResumeProbes()
        TaskScheduler.rescheduleAll(this)
    }

    companion object {
        lateinit var instance: AfarMessageApp
            private set
    }
}
