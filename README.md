# Новогодний снег

Сборка: залей папку в GitHub-репозиторий (ветка main), во вкладке Actions
запустится «Build APK», готовый app-debug.apk будет в Artifacts.

Настройки в SnowService.kt (companion object):
- FAST_DP_PER_MS: меньше число = легче «смести» сугробы быстрым свайпом
- SHAKE_AFTER_MS, BURST_GAP_MS: тайминги медленного свайпа
