# Путевой учёт

Telegram Mini App для учёта доходов водителя: ходки из справочника маршрутов, обмен европоддонов, журнал заправок. Суммы в гривнах.

Статическая страница (`index.html`), размещается на GitHub Pages. Записи хранятся в Telegram CloudStorage пользователя, сервер не нужен.

## Android

Папка `android/` — приложение для Android, которое показывает тот же `index.html` (копируется при сборке), записи хранит в телефоне. APK собирает GitHub Actions (`.github/workflows/android.yml`); после изменений в `main` свежий `putevoy-uchet.apk` появляется в релизе «android» в разделе Releases. Перенос записей между Telegram и Android: вкладка «Итоги» → «Перенос записей».

## iPhone

Через Expo Go (основной способ): папка `expo/` — приложение Expo с тем же `index.html` в WebView, записи в телефоне (AsyncStorage). После изменений в `main` workflow `.github/workflows/expo.yml` публикует его через EAS Update в аккаунт Expo владельца (нужен секрет `EXPO_TOKEN`). На iPhone: Expo Go из App Store → войти в тот же аккаунт → проект «Путевой учёт».

Приложение: папка `ios/` — обёртка WKWebView с тем же `index.html` (копируется при сборке), записи хранит в телефоне. Неподписанный `putevoy-uchet.ipa` собирает GitHub Actions (`.github/workflows/ios.yml`) и кладёт в релиз «ios»; на iPhone ставится через Sideloadly с бесплатным Apple ID (подпись на 7 дней, потом переустановка поверх, записи сохраняются).

Без установки приложения та же страница устанавливается на iPhone без App Store: открыть https://pro100gleb-1310.github.io/track-tracker/ в Safari → «Поделиться» → «На экран „Домой“». Работает как отдельное приложение на весь экран и без интернета (`manifest.webmanifest`, `sw.js`, `icons/`). Записи хранятся в телефоне; перенос из Telegram или Android: «Итоги» → «Перенос записей».

## Автопарк (хозяин и водители)

Папка `park/` — приложение для автопарка: хозяин (ПК и Android) вносит ходки и ремонты, видит отчёты по машинам и водителям и напоминания ТО по пробегу; водители (Android) вносят заправки с пробегом и, по желанию, поддоны, видят свой заработок. Данные в бесплатном Firebase (Spark), без связи записи ждут в телефоне. Правила доступа — `firestore.rules`, настройка — `park/ИНСТРУКЦИЯ.md`. На ПК: `https://pro100gleb-1310.github.io/track-tracker/park/`, на Android — `avtopark.apk` из релиза «park» (собирается тем же GitHub Actions).

Для ПК хозяина есть программа `avtopark.exe` (папка `desktop/`, Electron, та же страница `park/`), её собирает `.github/workflows/desktop.yml` и публикует в релиз «park-pc».
