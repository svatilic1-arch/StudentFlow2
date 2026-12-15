# StudentFlow

Расписание на 6 дней (Пн–Сб), пара по умолчанию 80 минут.

## Сборка APK
Нужны JDK 17+ и Android SDK (platform 35, build-tools). Проще всего — Android Studio (Open → Build → Build APK).

Из консоли:
    ./gradlew assembleDebug
Готовый файл: `app/build/outputs/apk/debug/app-debug.apk` (устанавливается на телефон напрямую).

Без установки чего-либо: залейте проект на GitHub и запустите workflow **Build APK** (вкладка Actions) — APK появится в артефактах.

## Виджеты
Долгое нажатие на рабочем столе → Виджеты → StudentFlow (2×2 и 4×2), либо кнопки в Настройках → «Виджеты».
