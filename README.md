# Somfy Garage Auto

Minimalistyczne sterowanie bramą garażową Somfy (Connectivity Kit / TaHoma przez Overkiz OAuth2):
- `somfy_cli.py` — narzędzie CLI w Pythonie do logowania OAuth2, podglądu urządzeń i testowego otwierania/zamykania.
- `android-app/` — prosta aplikacja Android + Android Auto (`androidx.car.app.category.IOT`) z dwoma przyciskami (**OTWÓRZ** i **ZAMKNIJ**).

## Funkcje aplikacji Android Auto
- Jednorazowe logowanie kontem Somfy na ekranie telefonu (tokeny odświeżane automatycznie przez Ginaite OAuth2).
- Dwa duże przyciski w Android Auto: **OTWÓRZ** i **ZAMKNIJ**.
- Opcjonalne ponowienie otwierania w ustawieniach aplikacji na telefonie:
  - **Domyślnie wyłączone (`1×`)**: kliknięcie **OTWÓRZ** wysyła komendę `open` jeden raz.
  - **Po włączeniu (`2×`)**: wysyła `open`, czeka 4 sekundy i wysyła `open` drugi raz (kliknięcie **ZAMKNIJ** anuluje oczekujące ponowienie).

## Budowanie lokalnie
```bash
cd android-app
./gradlew assembleDebug assembleRelease bundleRelease
```

## Artefakty w GitHub Actions
Workflow `.github/workflows/build-android.yml` automatycznie buduje paczki i publikuje artefakty (`BramaSomfy-debug-apk`, `BramaSomfy-release-apk`, `BramaSomfy-release-aab`) w zakładce **Actions** przy każdym pushu.

Opcjonalnie do podpisanych wydań w CI można dodać w **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
