package com.jrybicki.bmwsstexhaust.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Android Auto IOT CarAppService entry point.
 *
 * Declared in AndroidManifest.xml with category `androidx.car.app.category.IOT`.
 */
class ExhaustCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator {
        // Personal/sideloaded app: allow real Android Auto head units and Desktop Head Unit (DHU)
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return ExhaustCarSession()
    }
}
