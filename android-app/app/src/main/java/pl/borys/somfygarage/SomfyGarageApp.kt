package pl.borys.somfygarage

import android.app.Application
import pl.borys.somfygarage.data.GarageController
import pl.borys.somfygarage.data.SessionStore
import pl.borys.somfygarage.data.SomfyApiClient

class SomfyGarageApp : Application() {
    lateinit var sessionStore: SessionStore
        private set
    lateinit var apiClient: SomfyApiClient
        private set
    lateinit var garageController: GarageController
        private set

    override fun onCreate() {
        super.onCreate()
        sessionStore = SessionStore(this)
        apiClient = SomfyApiClient(sessionStore)
        garageController = GarageController(apiClient, sessionStore)
    }
}
