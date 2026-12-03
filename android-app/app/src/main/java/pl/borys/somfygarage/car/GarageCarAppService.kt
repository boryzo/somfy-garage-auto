package pl.borys.somfygarage.car

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.CarAppService
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import pl.borys.somfygarage.R
import pl.borys.somfygarage.SomfyGarageApp
import pl.borys.somfygarage.data.GarageUiState

class GarageCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return GarageSession()
    }
}

class GarageSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        return GarageScreen(carContext)
    }
}

class GarageScreen(carContext: CarContext) : Screen(carContext), DefaultLifecycleObserver {

    private val app = carContext.applicationContext as SomfyGarageApp
    private val mainHandler = Handler(Looper.getMainLooper())
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var currentState = app.garageController.uiState.value

    init {
        lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        collectorJob?.cancel()
        collectorJob = uiScope.launch {
            app.garageController.uiState.collect { state ->
                currentState = state
                invalidate()
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        collectorJob?.cancel()
        collectorJob = null
    }

    override fun onDestroy(owner: LifecycleOwner) {
        uiScope.cancel()
    }

    override fun onGetTemplate(): Template {
        val session = app.apiClient.currentSession()
        if (session == null || session.deviceUrl.isNullOrBlank()) {
            return MessageTemplate.Builder(
                "Zaloguj się najpierw w aplikacji \"Brama Somfy\" na telefonie."
            )
                .setTitle("Brama Garażowa")
                .setHeaderAction(Action.APP_ICON)
                .addAction(
                    Action.Builder()
                        .setTitle("Odśwież")
                        .setOnClickListener { invalidate() }
                        .build()
                )
                .build()
        }

        val openIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_garage_open)
        )
            .setTint(CarColor.GREEN)
            .build()

        val closeIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_garage_close)
        )
            .setTint(CarColor.RED)
            .build()

        val listBuilder = ItemList.Builder()
            .addItem(
                GridItem.Builder()
                    .setTitle("OTWÓRZ")
                    .setText(currentState.openSubtitle)
                    .setImage(openIcon, GridItem.IMAGE_TYPE_ICON)
                    .setOnClickListener {
                        app.garageController.open { msg ->
                            showCarToast(msg)
                        }
                    }
                    .build()
            )
            .addItem(
                GridItem.Builder()
                    .setTitle("ZAMKNIJ")
                    .setText(currentState.closeSubtitle)
                    .setImage(closeIcon, GridItem.IMAGE_TYPE_ICON)
                    .setOnClickListener {
                        app.garageController.close { msg ->
                            showCarToast(msg)
                        }
                    }
                    .build()
            )

        val title = session.deviceLabel?.takeIf { it.isNotBlank() } ?: "Brama Garażowa"
        return GridTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun showCarToast(message: String) {
        mainHandler.post {
            runCatching {
                CarToast.makeText(carContext, message, CarToast.LENGTH_SHORT).show()
            }
        }
    }
}
