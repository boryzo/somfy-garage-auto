package pl.borys.somfygarage.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class GarageUiState(
    val openSubtitle: String = "Otwórz bramę",
    val closeSubtitle: String = "Zamknij bramę",
    val statusBanner: String = "Gotowa",
    val isBusy: Boolean = false,
)

class GarageController(
    private val apiClient: SomfyApiClient,
    private val sessionStore: SessionStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _uiState = MutableStateFlow(buildIdleState())
    val uiState: StateFlow<GarageUiState> = _uiState.asStateFlow()

    fun refreshIdleState() {
        if (!_uiState.value.isBusy) {
            _uiState.value = buildIdleState()
        }
    }

    fun open(onFeedback: ((String) -> Unit)? = null) {
        val retryAfterDelay = sessionStore.isRetryOpenAfterDelay()
        val delaySeconds = sessionStore.getRetryDelaySeconds()
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                if (!retryAfterDelay) {
                    _uiState.value = GarageUiState(
                        openSubtitle = "Otwieram...",
                        closeSubtitle = "Zamknij bramę",
                        statusBanner = "Wysyłam Otwórz...",
                        isBusy = true,
                    )
                    apiClient.sendCommand("open")
                    onFeedback?.invoke("Wysłano Otwórz")

                    _uiState.value = GarageUiState(
                        openSubtitle = "Wysłano (OK)",
                        closeSubtitle = "Zamknij bramę",
                        statusBanner = "Wysłano Otwórz",
                        isBusy = false,
                    )
                    return@launch
                }

                _uiState.value = GarageUiState(
                    openSubtitle = "Wysyłam 1/2...",
                    closeSubtitle = "Zamknij bramę",
                    statusBanner = "Wysyłam Otwórz (1/2)...",
                    isBusy = true,
                )
                apiClient.sendCommand("open")
                onFeedback?.invoke("Otwórz (1/2) wysłane — ponowię za ${delaySeconds}s")

                _uiState.value = GarageUiState(
                    openSubtitle = "Ponowię za ${delaySeconds}s...",
                    closeSubtitle = "Zamknij (anuluje retry)",
                    statusBanner = "Oczekuję ${delaySeconds}s przed ponowieniem...",
                    isBusy = true,
                )
                delay(delaySeconds * 1_000L)

                _uiState.value = GarageUiState(
                    openSubtitle = "Ponawiam (2/2)...",
                    closeSubtitle = "Zamknij bramę",
                    statusBanner = "Ponawiam Otwórz (2/2)...",
                    isBusy = true,
                )
                apiClient.sendCommand("open")
                onFeedback?.invoke("Ponowiono Otwórz (2/2)")

                _uiState.value = GarageUiState(
                    openSubtitle = "Wysłano x2 (OK)",
                    closeSubtitle = "Zamknij bramę",
                    statusBanner = "Wysłano Otwórz (1/2 + po ${delaySeconds}s 2/2)",
                    isBusy = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Błąd wysyłania Otwórz"
                onFeedback?.invoke(msg)
                _uiState.value = GarageUiState(
                    openSubtitle = "Błąd — spróbuj ponownie",
                    closeSubtitle = "Zamknij bramę",
                    statusBanner = msg,
                    isBusy = false,
                )
            }
        }
    }

    fun close(onFeedback: ((String) -> Unit)? = null) {
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                _uiState.value = GarageUiState(
                    openSubtitle = defaultOpenSubtitle(),
                    closeSubtitle = "Zamykam...",
                    statusBanner = "Wysyłam Zamknij...",
                    isBusy = true,
                )
                apiClient.sendCommand("close")
                onFeedback?.invoke("Wysłano Zamknij")

                _uiState.value = GarageUiState(
                    openSubtitle = defaultOpenSubtitle(),
                    closeSubtitle = "Wysłano (OK)",
                    statusBanner = "Wysłano Zamknij",
                    isBusy = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Błąd wysyłania Zamknij"
                onFeedback?.invoke(msg)
                _uiState.value = GarageUiState(
                    openSubtitle = defaultOpenSubtitle(),
                    closeSubtitle = "Błąd — spróbuj ponownie",
                    statusBanner = msg,
                    isBusy = false,
                )
            }
        }
    }

    private fun buildIdleState(): GarageUiState = GarageUiState(
        openSubtitle = defaultOpenSubtitle(),
        closeSubtitle = "Zamknij bramę",
        statusBanner = "Gotowa",
        isBusy = false,
    )

    private fun defaultOpenSubtitle(): String {
        return if (sessionStore.isRetryOpenAfterDelay()) {
            val delaySeconds = sessionStore.getRetryDelaySeconds()
            "Wyśle 2x (od razu + po ${delaySeconds}s)"
        } else {
            "Otwórz bramę"
        }
    }
}
