package com.jrybicki.bmwsstexhaust.car

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jrybicki.bmwsstexhaust.ExhaustApp

class ExhaustCarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen {
        val app = carContext.applicationContext as ExhaustApp

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                app.repository.connectOnCarLaunch()
            }
        })

        return ExhaustCarScreen(carContext, app.repository)
    }
}
