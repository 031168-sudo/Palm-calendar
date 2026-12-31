# App Store — публикация DateBook

Состояние на 28.12.2026. Всё, что сделано для App Store, лежит в `main` репозитория
`031168-sudo/Palm-calendar`; откатывать коммиты `3524582..29790f2` не стали — они рабочие,
просто публикация ещё не закончена.

## Обновление 28.12.2026

- Скриншоты App Store загружены в App Store Connect: `ru` и `en-US`, iPhone `APP_IPHONE_61`
  (1206×2622, 10 шт.) и iPad `APP_IPAD_PRO_3GEN_129` (2064×2752, 10 шт.) — из ветки `store-screens`
  (`final/...`), workflow `iOS store screenshots` теперь сам собирает картинки
  (`docs/appstore/make_store_images.py`) и коммитит только `final/`. Шрифты — в `docs/appstore/fonts/`
  (на macOS нет системных DejaVu). Сырые снимки и `final` также в артефакте прогона.
  В наборе 10 экранов: 8-й поиск заполнен реальным запросом «Сергей»/«Sergey» (поле поиска на скриншоте
  рисуется нередактируемым, чтобы iOS не открывал клавиатуру с подсказкой), 10-й — коллаж тем
  оформления (`10_themes.png`, кадры `theme_green/pink/burgundy` снимаются скриптом `ios_store_shots.sh`
  через `DATEBOOK_THEME`/`DATEBOOK_MODE`).
- К версии 1.0 привязана сборка **1.0 (62)** (в ней кнопка «Политика конфиденциальности» в настройках;
  сборка 62 в TestFlight).
- App Privacy: пользователь заполнил вручную — **Data Not Collected**.
- App Review Information заполнено через API (`asc-store.yml mode=review`): контакт Андрей Макаров,
  +79032440001, info@alfanomy.ru, демо-аккаунт не требуется; данные контакта лежат в secrets
  `ASC_REVIEW_FIRST/LAST/PHONE/EMAIL`.
- Поле «Что нового» (`whatsNew`) для первой версии Apple через API менять не даёт
  (`STATE_ERROR: Attribute 'whatsNew' cannot be edited at this time`) — убрано из `update_metadata`,
  в `metadata.json` текст остаётся для App Store Connect/ручного заполнения.
- Видео App Preview (886×1920, 24 fps, 29,2 с, H.264 + AAC) — `docs/appstore/DateBook-appstore-preview-ru.mp4`
  и `DateBook-appstore-preview-en-US.mp4`: заставка DateBook → все 10 оформленных слайдов App Store с
  подписями и рамками → финальная заставка, плавные переходы и своя синтезированная музыка (без чужих прав).
  Собирается `docs/appstore/make_preview_video.py <final/ru/iphone> <ru|en> <out.mp4>` из `final`
  ветки `store-screens` (или артефакта `store-shots-N`). В App Store Connect ещё не загружалось —
  добавляется вручную в App Previews (или дописать загрузку через API).
- 28.12: App Previews (видео ru/en-US, 886×1920, 29,2 с) загружены через API (`mode=previews`); первый
  вариант с моно-звуком Apple отклонила (`ASSET_FAILED`), перекодировано в H.264 High Profile Level 4.0 +
  стерео AAC 256 кбит/с 44.1 кГц — стало `COMPLETE`.
- Заполнена форма **App Compliance** (руками): AI Generated or Synthetic Content = No, Security Assessment
  = No (без неё отправка блокировалась `STATE_ERROR.PPM.compliance.form.SECURITYASF395E...`).
- Версия **1.0 отправлена на проверку** 28.12.2026 через API (`mode=submit`, Review Submissions API):
  статус `WAITING_FOR_REVIEW` (submission id `a6e2932c-6ed6-4325-9c62-c57a00dcc82f`), сборка 62,
  40 скриншотов, 2 видео, App Privacy, Review Information. После одобрения выйдет автоматически
  (`AFTER_APPROVAL`).

## Карточка в App Store Connect

- Приложение: **DateBook Календарь** / **DateBook Calendar**, bundle `ru.palmdate.app`,
  App Store Connect app id `6823162694`.
- Черновик версии **1.0**: id `38e8ea7c-b050-499c-8e49-75ba2740b30e`,
  состояние `PREPARE_FOR_SUBMISSION`, тип выпуска `AFTER_APPROVAL`,
  копирайт `2026 Alfanomy`, `contentRightsDeclaration = DOES_NOT_USE_THIRD_PARTY_CONTENT`.
- Заполнено через API (workflow `ASC store`, режим `metadata`):
  - локализация версии `ru` (id `5d3dd520-0495-4710-b923-dc761aab266e`) и созданная `en-US`:
    название, подзаголовок, описание, ключевые слова, промо-текст, ссылки поддержки,
    маркетинга и политики конфиденциальности;
  - локализации карточки приложения `ru` (id `b86d7997-fcb5-43a8-bb93-2fdf23376677`) и `en-US`:
    название, подзаголовок, ссылка на политику;
  - категории: основная `PRODUCTIVITY`, дополнительная `BUSINESS`;
  - возрастной рейтинг: id `706a8a4f-a6c9-4f45-8fba-47ebdfc184f7`, все пункты «нет»
    (`ageRatingOverrideV2 = NONE`, `koreaAgeRatingOverride = NONE`).
- **Скриншоты в App Store Connect НЕ загружены.** Наборы `appScreenshotSets` пустые.
- **Сборка к версии 1.0 НЕ привязана** (`mode=build` ещё не запускали).
  В TestFlight сборка **#61** версии **1.0** собрана и роздана тестировщикам.
- **App Privacy (конфиденциальность приложения) не заполнено** — нужно указать
  `Data Not Collected` (приложение без сервера, аналитики и сторонних SDK).
- **App Review Information** (`appStoreReviewDetail`) не заполнено — в API отчёт показывает `null`.
- **GitHub Pages не включён**, поэтому ссылки политики/поддержки
  `https://031168-sudo.github.io/Palm-calendar/...` пока не открываются; workflow `Pages` падает.
- Соглашения/цена/доступность (Agreements, Tax, Banking; цена «Бесплатно»; EU DSA trader)
  через API не проверялись и не менялись.

## Файлы и workflows

- `iosApp/project.yml`: `MARKETING_VERSION` поднят до `1.0` (у обоих таргетов — приложения и виджета).
- `.github/testflight-trigger.txt`: номер для запуска `iOS TestFlight` (сейчас `1798387000`,
  сборка #61 уже ушла).
- `.github/ios-store-trigger.txt`: триггер `iOS store screenshots` (сейчас `1798387200`).
- `.github/scripts/ios_store_shots.sh` + `.github/workflows/ios-store-shots.yml`:
  собирают приложение для симулятора, снимают сырые экраны iPhone 6.3" и iPad 13" на `ru` и `en`
  в ветку `store-screens` (в корень ветки, папки `ru/iphone/*.png`, `en/ipad/*.png` и т.д.).
  В `DayScreen.kt` и `MainViewController.kt` для снимков добавлены отладочные флаги
  (`DATEBOOK_LANG`, `DATEBOOK_SEED`, `DATEBOOK_VIEW`, `DATEBOOK_DETAILS`, `DATEBOOK_OPEN_NEW`,
  `DATEBOOK_SHOW`) и демо-наполнение календаря; на обычную работу не влияют.
- `docs/appstore/make_store_images.py` — сборка готовых картинок с подписями из сырых снимков:
  `python3 docs/appstore/make_store_images.py <raw_dir> <final_dir>`
  (iPhone 1206×2622, iPad 2064×2752; тёмная тема для `09_day_dark`).
- `docs/appstore/metadata.json` — тексты, ссылки и `bundleId`/`version` для API.
- `.github/scripts/asc_store.py` + `.github/workflows/asc-store.yml` —
  ручной workflow с `mode=all|metadata|screenshots|build`:
  - `metadata` — тексты, категории, возрастной рейтинг, права, ссылки;
  - `screenshots` — берёт ветку `store-screens`, распаковывает из неё папку `final`
    и загружает `final/<locale>/<iphone|ipad>/*.png` в наборы `APP_IPHONE_61` и `APP_IPAD_PRO_3GEN_129`;
  - `build` — привязывает последнюю `VALID`-сборку версии 1.0 к карточке;
  - `all` — всё три шага.
- `.github/scripts/asc_inspect.py` + `.github/workflows/asc-inspect.yml` — ручной отчёт
  о состоянии карточки (приложение, версии, локализации, наборы скриншотов, review detail,
  app info, попытки запросов по приватности/соглашениям/цене/доступности).
- `site/privacy.html`, `site/support.html`, `site/en/privacy.html`, `site/en/support.html` —
  страницы для ссылок карточки.
- `.github/scripts/asc_distribute.py` + `asc-distribute.yml` — раздача сборок TestFlight
  (использовалось для #60/#61; триггер `.github/asc-distribute-trigger.txt`).

Секреты App Store Connect лежат в GitHub Actions репозитория:
`ASC_KEY_P8`, `ASC_KEY_ID`, `ASC_ISSUER_ID` (старый ключ `GV45V52T4D` когда-нибудь отозвать).
В коде и логах значения секретов не печатать.

## Известные хвосты и грабли

- Ветки `store-screens` на GitHub ещё нет: первый прогон `iOS store screenshots`
  (run `52112940558`) был отменён. Сценарий съёмки на симуляторе надо проверить.
- `ios-store-shots.yml` кладёт **сырые** снимки в корень `store-screens`, а `asc-store.yml`
  ждёт в этой ветке папку `final/`. Автоматического шага, который запускает
  `make_store_images.py` и коммитит `final/`, нет — нужно либо прогнать скрипт и положить
  `final/` в ветку вручную, либо добавить шаг в workflow.
- **Несоответствие локали:** `make_store_images.py` пишет папку `en`, а `asc_store.py`
  ищет ключ локали `en-US` (`final/en-US/...`). Перед загрузкой скриншотов либо
  переименовать `final/en` в `final/en-US`, либо поправить скрипт (не проверено).
- Загрузка скриншотов (`mode=screenshots`) и привязка сборки (`mode=build`) ещё ни разу
  не запускались на реальных данных — при первом запуске смотреть лог.
- Отправки версии на проверку (submission) в `asc_store.py` нет — после заполнения
  App Privacy, Review Information, скриншотов и привязки сборки отправлять через
  App Store Connect или дописать API-шаг.
- Прогон `Tests and screenshots` run `52114129676` на `29790f2` упал не из-за кода:
  Maven Central отдавал `429` на `org.robolectric:android-all-instrumented:14-...`
  (все 177 тестов упали на скачивании артефакта). Повторить прогон.
- Прогон `ASC store` run `52113403944` упал с `409 STATE_ERROR.AGE_RATING_OVERRIDE_V1_AND_V2_NOT_ALLOWED`
  (одновременно передавались `ageRatingOverride` и `ageRatingOverrideV2`); исправлено,
  следующий прогон `52113750220` прошёл — возрастной рейтинг `ok`.

## Что нужно сделать руками в App Store Connect

1. **GitHub Pages** (один раз): репозиторий → Settings → Pages → Build and deployment →
   Source: **GitHub Actions**. После этого перезапустить workflow `Pages (промо-страница)`
   (`gh workflow run pages.yml`) и проверить:
   - `https://031168-sudo.github.io/Palm-calendar/privacy.html`
   - `https://031168-sudo.github.io/Palm-calendar/support.html`
   - `https://031168-sudo.github.io/Palm-calendar/en/privacy.html`
   - `https://031168-sudo.github.io/Palm-calendar/en/support.html`
2. **Конфиденциальность приложения** (App Privacy): в карточке приложения указать
   **Data Not Collected** (данные не собираются). Приложение не использует сервер,
   аналитику, рекламу и сторонние SDK; календарь и контакты читаются на устройстве.
3. **Бизнес**: проверить, что подписаны соглашения (Agreements, Tax, Banking) и указана
   цена (бесплатно). При необходимости заполнить статус торговца для ЕС (DSA trader).
4. **Информация для проверки** (App Review Information): имя, фамилия, телефон и email
   контактного лица; демо-аккаунт не нужен.
5. Сделать и загрузить скриншоты в `store-screens/final/<locale>/...`, затем выполнить
   `mode=screenshots` и `mode=build`, проверить карточку через `ASC inspect` и отправить
   версию на проверку.

## Полезные команды

```bash
export PATH="$HOME/.local/bin:$PATH"

# отчёт о состоянии карточки (результат — в логе прогона)
gh workflow run asc-inspect.yml -R 031168-sudo/Palm-calendar --ref main
gh run list -R 031168-sudo/Palm-calendar --workflow asc-inspect.yml --limit 1
gh run view <run-id> -R 031168-sudo/Palm-calendar --log

# обновление карточки / скриншотов / сборки
gh workflow run asc-store.yml -R 031168-sudo/Palm-calendar --ref main -f mode=metadata
gh workflow run asc-store.yml -R 031168-sudo/Palm-calendar --ref main -f mode=screenshots
gh workflow run asc-store.yml -R 031168-sudo/Palm-calendar --ref main -f mode=build
gh workflow run ios-store-shots.yml -R 031168-sudo/Palm-calendar --ref main

# список прогонов и ветка со снимками
gh run list -R 031168-sudo/Palm-calendar --limit 10
git fetch origin store-screens:refs/remotes/origin/store-screens
```

## Ссылки на сайт: перенос с GitHub Pages на alfanomy.ru/datebook (31.12.2026)

- В `docs/appstore/metadata.json` адреса политики, поддержки и сайта заменены на
  `https://alfanomy.ru/datebook/` (RU) и `https://alfanomy.ru/datebook/en/` (EN);
  страницы на хостинге открываются (200).
- В `asc_store.py` добавлен режим `urls` (только ссылки), в `asc-store.yml` — вариант `urls`.
- Для уже опубликованной версии 1.0 Apple менять эти поля через API не даёт:
  `privacyPolicyUrl cannot be modified in the current state`,
  `marketingUrl/supportUrl cannot be edited at this time` (прогон `52949429513`).
- Ссылки в карточке App Store обновятся только с новой версией (1.0.1) после проверки;
  для неё достаточно запустить `ASC store` с `mode=urls` (или `mode=metadata`) и отправить версию.
