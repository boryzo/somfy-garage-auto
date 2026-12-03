# Somfy Garage Auto

Minimalistyczne sterowanie bramą garażową Somfy (Connectivity Kit / TaHoma przez Overkiz OAuth2):
- `somfy_cli.py` — narzędzie CLI w Pythonie do logowania OAuth2, podglądu urządzeń i testowego otwierania/zamykania.
- `android-app/` — prosta aplikacja Android + Android Auto (`androidx.car.app.category.IOT`) z dwoma przyciskami (**OTWÓRZ** i **ZAMKNIJ**).

## Funkcje aplikacji Android Auto
- Jednorazowe logowanie kontem Somfy na ekranie telefonu (tokeny odświeżane automatycznie przez Ginaite OAuth2).
- Dwa duże przyciski w Android Auto: **OTWÓRZ** i **ZAMKNIJ**.
- Opcjonalne ponowienie otwierania w ustawieniach aplikacji na telefonie:
  - **Domyślnie wyłączone (`1×`)**: kliknięcie **OTWÓRZ** wysyła komendę `open` jeden raz.
  - **Po włączeniu (`2×`)**: wysyła `open`, czeka ustawiony czas (domyślnie 8 s, konfigurowalne 1–60 s na ekranie telefonu) i wysyła `open` drugi raz (kliknięcie **ZAMKNIJ** anuluje oczekujące ponowienie).

## Budowanie lokalnie
```bash
cd android-app
./gradlew assembleDebug assembleRelease bundleRelease
```

## Artefakty i automatyczny deploy do Google Play (GitHub Actions)
Workflow `.github/workflows/build-android.yml` przy każdym pushu na `main` buduje i publikuje artefakty (`BramaSomfy-debug-apk`, `BramaSomfy-release-apk`, `BramaSomfy-release-aab`) w zakładce **Actions**, a po skonfigurowaniu sekretów automatycznie wysyła podpisany plik `.aab` na ścieżkę **Testy wewnętrzne (`internal`)** w Google Play Console.

Wymagane sekrety w **Settings → Secrets and variables → Actions**:
1. Podpis release (ten sam klucz, którym podpisano pierwsze `.aab` w Play Console):
   - `KEYSTORE_BASE64` (`base64 -i android-app/keystore/somfy-release.jks | pbcopy`)
   - `KEYSTORE_PASSWORD`
   - `KEY_ALIAS`
   - `KEY_PASSWORD`
2. Dostęp do Google Play Developer API:
   - `PLAY_SERVICE_ACCOUNT_JSON` (zawartość pliku JSON konta usługi z Google Cloud z włączonym *Google Play Android Developer API*, zaproszonego w Play Console w **Użytkownicy i uprawnienia** z uprawnieniami do wydań w testach).
