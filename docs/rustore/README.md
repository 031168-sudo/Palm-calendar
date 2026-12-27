# RuStore — публикация DateBook

Состояние на 27.12.2026: всё для карточки и release-сборки подготовлено в `main`;
осталось один раз включить GitHub Pages, завести секреты в GitHub Actions и
заполнить карточку в RuStore Консоли (аккаунт Alfanomy).

## Что подготовлено

- **Release-сборка.** `app/build.gradle.kts`: `versionName = 1.0.0`,
  `versionCode` = номер прогона `Build APK`, тип `release` подписывается
  release-ключом из секретов GitHub (`RELEASE_KEYSTORE_BASE64`,
  `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`).
  `build.yml` собирает `DateBook-release.apk` и кладёт его в релиз `build-N`
  рядом с отладочным `DateBook.apk`:
  `https://github.com/031168-sudo/Palm-calendar/releases/latest/download/DateBook-release.apk`
  (сборка release — только если секреты заведены).
- **Ключ подписи.** Сгенерирован `CN=Alfanomy DateBook, O=Alfanomy, C=RU`
  (RSA 4096, действует до 2056 г.). Копия лежит на сервере:
  `/home/andrey/DateBook-keys/datebook-release.p12` и пароль в
  `/home/andrey/DateBook-keys/credentials.txt` (права 600). **Сохрани копию
  ключа и пароль у себя** — без него нельзя будет выпускать обновления в RuStore.
  Пароль и base64 ключа в чат не выводить.
- **Проверка обновлений убрана** из Android-приложения (кнопка «Проверить
  обновление» и ссылка на GitHub APK), разрешение `INTERNET` удалено из
  манифеста. Обновления идут через RuStore.
- **Иконка 512×512:** `docs/rustore/icon-512.png` (фон #1E3A6E без прозрачных
  краёв; рисуется `docs/icon-gen.py`, `render(..., 512)`).
- **Скриншоты:** `docs/rustore/screenshots/01…10_*.jpg`, 1080×1920 (9:16),
  собираются `python3 docs/rustore/make_store_images.py` из `site/assets/img/phone`
  и `site/assets/img/themes` (`10_themes.jpg` — коллаж тем оформления).
- **Скриншоты для планшета:** `docs/rustore/screenshots_tablet/01…08_*.jpg`,
  1920×1080 (16:9), те же подписи; исходники — снимки `tablet_land` из
  `/tmp/opencode/datebook-shots/tablet_land` (ветка `screenshots`).
- **Видео:** `docs/rustore/DateBook-rustore-video.mp4` (1080×1920, 29 с, заставка →
  все 10 экранов → финал, плавные переходы), собирается
  `FFMPEG=/home/andrey/photo/bin/ffmpeg python3 docs/rustore/make_store_video.py`.
  В карточке RuStore видео добавляется ссылкой из VK Видео.
- **Тексты и API:** `docs/rustore/metadata.json`, `tools/rustore_store.py`,
  `.github/workflows/rustore.yml` (режимы `inspect` / `prepare` / `submit`;
  API работает после того, как приложение один раз создано в Консоли).

## Секреты GitHub Actions (Settings → Secrets and variables → Actions)

Названия одинаковые с проектом Claude/Alfanomy:

- `RELEASE_KEYSTORE_BASE64` — `/home/andrey/DateBook-keys/datebook-release.p12` в base64 в одну строку;
- `RELEASE_KEYSTORE_PASSWORD` — пароль из `credentials.txt`;
- `RELEASE_KEY_ALIAS` — `datebook`;
- `RELEASE_KEY_PASSWORD` — тот же пароль;
- `RUSTORE_KEY_ID`, `RUSTORE_PRIVATE_KEY` — ключ API RuStore из
  «RuStore Консоль → Компания → API RuStore» (те же, что в проекте Claude).

## Что сделать руками один раз

1. **GitHub Pages** (для ссылки политики): репозиторий → Settings → Pages →
   Build and deployment → Source: **GitHub Actions**. Затем запустить workflow
   `Pages (промо-страница)` и проверить
   `https://031168-sudo.github.io/Palm-calendar/privacy.html`.
2. **RuStore Консоль** (console.rustore.ru, аккаунт Alfanomy) →
   Приложения → **Добавить приложение** → название `DateBook Календарь`.
3. Загрузить версию: файл
   `https://github.com/031168-sudo/Palm-calendar/releases/latest/download/DateBook-release.apk`
   (должен быть собран после появления секретов подписи).
4. Заполнить карточку по текстам ниже, загрузить иконку и скриншоты, заполнить
   «Безопасность данных пользователя» и отправить на модерацию.
5. После публикации первой версии следующие можно готовить через
   workflow `RuStore publish` (`mode=prepare`, затем `mode=submit`).

## Поля карточки (копировать)

- **Название:** `DateBook Календарь` (18 символов, лимит 30)
- **Краткое описание:** `Календарь с людьми и итогами: звонки, встречи, задачи, выезды`
- **Категория:** Продуктивность (если в списке есть «Бизнес» — можно уточнить)
- **Возрастное ограничение:** 0+
- **Поисковые теги:** `календарь`, `ежедневник`, `планировщик`, `задачи`, `CRM`
- **Способы связи:** email `info@alfanomy.ru`, сайт `https://alfanomy.ru/datebook/`
- **Политика конфиденциальности:**
  `https://031168-sudo.github.io/Palm-calendar/privacy.html`
- **Поддержка:** `https://031168-sudo.github.io/Palm-calendar/support.html`
- **Иконка:** `docs/rustore/icon-512.png`
- **Скриншоты телефона:** `docs/rustore/screenshots/01_*.jpg` … `10_themes.jpg` (10 шт.)
- **Скриншоты планшета:** `docs/rustore/screenshots_tablet/01_*.jpg` … `08_*.jpg` (8 шт., 1920×1080)
- **Видео:** `docs/rustore/DateBook-rustore-video.mp4` (загрузить в VK Видео и указать ссылку)

### Полное описание

Берётся из `docs/rustore/metadata.json` → `fullDescription`:

> DateBook — календарь для Android, в котором главное — люди.
>
> Звонок Сергею, встреча с Ольгой, билеты в театр — всё в одном дне. DateBook помнит не просто события, а с кем, о чём и чем закончилось. Он вырос из Palm Date Book и Agendus: строгий день, а у каждого события есть тип, человек и итог.
>
> Возможности:
> • Шесть типов событий: звонок, встреча, задача, выезд, письмо и событие — у каждого свой значок и цвет.
> • Люди из телефонной книги: «Позвонить», «Маршрут», «Написать» в один тап.
> • Лёгкая CRM: итоги событий, история общения и статистика по людям.
> • Синхронизация с календарём телефона и Google Календарём — события живут в системном календаре.
> • Выезды с адресом, кнопкой «Маршрут» и документами: билеты, посадочные, брони.
> • Повторяющиеся события, напоминания, дни рождения из контактов.
> • Виды «День», «Список», «Неделя», «Месяц», «Год» и виджет 4×4 на главном экране.
> • Темы оформления, тёмный режим, русский и English.
> • Резервная копия настроек, связей и итогов.
> • События и контакты обрабатываются на устройстве: у приложения нет своего сервера, рекламы и аналитики.

### Что нового в версии 1.0.0

`Первый выпуск DateBook в RuStore: звонки, встречи, задачи и выезды в системном календаре; итоги, история и статистика; виджет 4×4; темы и тёмный режим.`

### Безопасность данных — чувствительные разрешения

| Разрешение | Обоснование для RuStore |
|---|---|
| `READ_CALENDAR` | Показывает события из системного календаря пользователя — приложение является календарём. |
| `WRITE_CALENDAR` | Создаёт и изменяет события в системном календаре по действиям пользователя. |
| `READ_CONTACTS` | Сопоставляет событие с человеком из телефонной книги, показывает дни рождения, подставляет телефон, почту и адрес контакта. |
| `POST_NOTIFICATIONS` | Напоминания о событиях и днях рождения. |
| `RECEIVE_BOOT_COMPLETED` | Восстанавливает запланированные напоминания после перезагрузки устройства. |

**Категории и типы данных:** Контакты (имя, телефон, адрес, email) и календарь
(события, заметки к событиям). Данные обрабатываются только на устройстве,
не собираются и не передаются третьим лицам; своего сервера, аналитики и
рекламных SDK нет.

## Команды после мержа

```bash
export PATH="$HOME/.local/bin:$PATH"

# сборка (запускается сама на push в main; проверить, что в релизе есть DateBook-release.apk)
gh run list -R 031168-sudo/Palm-calendar --workflow build.yml --limit 3

# состояние приложения в RuStore (после создания карточки)
gh workflow run rustore.yml -R 031168-sudo/Palm-calendar --ref main -f mode=inspect
gh run list -R 031168-sudo/Palm-calendar --workflow rustore.yml --limit 1
gh run view <run-id> -R 031168-sudo/Palm-calendar --log

# новая версия: сначала дождаться сборки build-N, потом
gh workflow run rustore.yml -R 031168-sudo/Palm-calendar --ref main -f mode=prepare
gh workflow run rustore.yml -R 031168-sudo/Palm-calendar --ref main -f mode=submit
```

## Пересборка картинок

```bash
python3 docs/rustore/make_store_images.py
# иконка 512: docs/icon-gen.py, render("docs/rustore/icon-512.png", 512)
```
