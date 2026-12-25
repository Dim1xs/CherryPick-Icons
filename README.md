# CherryPick Icons Fork

# Attempt to add compatibility for ColorOS/OxygenOS **TABLET** System Launchers

> [!WARNING]  
> Latest changes were tested only on OxygenOS 16.1 on System Launcher 16.6.17

[Download APK](https://github.com/Dim1xs/CherryPick-Icons/actions/workflows/build.yml?query=branch%3Amain)

**v0.3.11** · [Релизы / releases](https://github.com/immorgue/CherryPick-Icons/releases) · [Ченжлог / changelog](CHANGELOG.md) · [Совместимость / compatibility](COMPATIBILITY.md)

Для этой версии нужен LSPosed с поддержкой libxposed API 102. После обновления перезапустите лаунчер.

This version requires LSPosed with libxposed API 102 support. Restart the launcher after updating.

[Русский](#русский) · [English](#english)

## Русский

Модуль LSPosed для стеклянного оформления системного лаунчера ColorOS, OxygenOS и realme UI.

### Как создавался проект

Проект был полностью навайбкожен с помощью **GPT 6.1 Sol**.
Участие автора проекта - воплощение идеи, создание логики работы и интерфейса.

### Возможности

- Автооформление иконок с режимами Off, Default, Clear и Tinted и отдельным выбором для списка приложений. Оттенок можно подобрать по обоям или вручную через Customize в режиме редактирования рабочего стола.
- Liquid Glass на базе Kyant, Frosted, Christmas и режим «Только цвет». У дока, папок и мультипапок свои настройки. На иконках можно включить анимированный снег.
- Стекло для совместимых виджетов фото, часов и погоды. Живое и статичное размытие обоев.
- Интерфейс COUI на базе CPI-KBE-S от Kostubet. Три темы, выбор языка и пресеты оформления с превью рабочего стола, импортом и экспортом. [Kostubet Topics](https://t.me/KostubetTopics)
- Настройки разметки рабочего стола, включая положение элементов, размеры и отступы.
- Редактор логотипов отдельных приложений с поиском, предпросмотром, настройкой размера и смещения.
- Опциональные анимации приложений в стиле iOS и экспериментальный музыкальный островок.

### Совместимость и установка

На устройстве с лаунчером 17.5.4 проверены основные сценарии. Для доступных APK лаунчеров 16.x и 17.x отдельно сверены DEX-контракты. Анимации приложений выключены по умолчанию. Поддержка завершена, доработки принимаются через pull request.

1. Установите APK, выдайте рут и включите CherryPick Icons в LSPosed.
2. В области действия выберите установленный системный лаунчер и CherryPick Icons.
3. Выберите Flux в системных настройках иконок.
4. Включите основной тумблер CherryPick и перезапустите лаунчер. Для экспериментального островка нужен System UI в области действия LSPosed.

[Подробный гайд по установке](INSTALL.md#русский)

### Сборка

Нужны JDK 17 и Android SDK с платформой API 37. Укажите путь к SDK в локальном
`local.properties` (`sdk.dir=...`) или через `ANDROID_HOME`.

```powershell
.\gradlew.bat assembleRelease lintRelease
```

Linux / macOS:

```sh
./gradlew assembleRelease lintRelease
```

APK появится в `app/build/outputs/apk/release/app-release.apk`.
Первой сборке нужен интернет для загрузки Gradle и зависимостей.

Ключи подписи в репозиторий не входят. Если есть локальный `app/debug.keystore`,
сборка использует его для совместимости с существующими тестовыми APK.
Иначе Gradle создаёт обычный локальный debug-ключ. Такие сборки предназначены
для разработки; для распространения нужно отдельно настроить постоянную подпись.
Обновление поверх установленного APK требует того же сертификата.

### Исходники

\- `app/src/main/java/com/cosmod/launcherglass/ui` - настройки и обмен с лаунчером.<br>
\- `app/src/main/java/com/cosmod/launcherglass/xposed` - хуки и материалы иконок, папок и фото.<br>
\- `app/src/main/java/com/cosmod/launcherglass/util` - получение и обработка обоев, диагностика.<br>
\- [ARCHITECTURE.md](ARCHITECTURE.md) - устройство рендера и история изменений.

Исторические ссылки `../scratch/...` в архитектурных заметках относятся к локальным
проверкам разработчика и не входят в публичные исходники.

### Собственный перевод

1. Скопируйте нужные XML-файлы со строками из [английских ресурсов](app/src/main/res/values) в `app/src/main/res/values-<язык>/`. Для регионального варианта используйте формат Android, например `values-b+pt+BR`.
2. Переведите текст в элементах `string`, `string-array` и `plurals`. Сохраните имена ресурсов, подстановки вроде `%1$d` и экранирование XML. Пропустите элементы с `translatable="false"` и добавьте нужные языку формы множественного числа.
3. Добавьте код BCP 47 в [locales_config.xml](app/src/main/res/xml/locales_config.xml). После сборки язык появится в CherryPick и в системных настройках языка приложения. Для включения перевода в проект откройте PR.

### Благодарности и лицензия

Спасибо [PixelLauncherEnhanced](https://github.com/Mahmud0808/PixelLauncherEnhanced) / Mahmud0808 за разрешение на использование файлов.
Спасибо [@anime_killer2009](https://t.me/anime_killer2009) и [Kostubet Topics](https://t.me/KostubetTopics) за помощь.
Подробности заимствований: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
Лицензия: [GNU GPL v3](COPYING).

### Поддержать проект

[Поддержать разработку через CloudTips](https://pay.cloudtips.ru/p/e6230fb4).

## English

An LSPosed module for glass effects in the ColorOS, OxygenOS, and realme UI system launchers.

### How this project was made

This project was entirely vibecoded with **GPT 6.1 Sol**.
The project author's contribution was bringing the idea to life, defining the product logic,
and creating the interface.

### Features

- Auto icon styling with Off, Default, Clear, and Tinted, plus a separate app drawer setting. The Customize menu in home screen edit mode lets you use a wallpaper-based tint or pick one manually.
- Kyant-based Liquid Glass, Frosted, Christmas, and Color Only. The dock, folders, and multi-folders have their own settings. Icons can show animated snow.
- Glass for compatible photo, clock, and weather widgets. Live and static wallpaper blur.
- COUI interface based on Kostubet's CPI-KBE-S. Three themes, a language picker, and saved appearance presets with home screen previews, import, and export. [Kostubet Topics](https://t.me/KostubetTopics)
- Desktop layout controls for vertical positions, item sizes, and spacing.
- Per-app logo editor with search, previews, size, and position controls.
- Optional iOS-style app animations and an experimental music island.

### Compatibility and installation

Key flows were tested on a device running launcher 17.5.4. DEX contracts were checked separately across the available 16.x and 17.x launcher APKs. App animations are off by default. Support for app animations has ended, and community fixes are welcome through pull requests.

1. Install the APK, grant root access and enable CherryPick Icons in LSPosed.
2. Select the installed system launcher and CherryPick Icons in the module scope.
3. Select Flux in the system icon settings.
4. Turn on CherryPick’s main switch and restart the launcher. The experimental music island requires System UI in the LSPosed scope.

[Detailed installation guide](INSTALL.md#english)

### Building

Use JDK 17 and Android SDK platform API 37. Set the SDK location in your local
`local.properties` (`sdk.dir=...`) or through `ANDROID_HOME`.

```powershell
.\gradlew.bat assembleRelease lintRelease
```

Linux / macOS:

```sh
./gradlew assembleRelease lintRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.
The first build needs an internet connection to download Gradle and dependencies.

Signing keys are excluded from this repository. If a local `app/debug.keystore` exists,
the build uses it to remain compatible with the existing test APKs. Otherwise, Gradle
generates a standard local debug key. These builds are intended for development;
distribution requires a separately configured, permanent signing identity.
Updating an installed APK requires the same signing certificate.

### Source layout

\- `app/src/main/java/com/cosmod/launcherglass/ui` - settings and launcher communication.<br>
\- `app/src/main/java/com/cosmod/launcherglass/xposed` - hooks and icon, folder, and photo materials.<br>
\- `app/src/main/java/com/cosmod/launcherglass/util` - wallpaper capture and processing, diagnostics.<br>
\- [ARCHITECTURE.md](ARCHITECTURE.md) - rendering architecture and change history.

Historical `../scratch/...` links in the architecture notes refer to local developer
validation artifacts and are not included in the published source.

### Adding a translation

1. Copy the XML files with text from the [English resources](app/src/main/res/values) into `app/src/main/res/values-<language>/`. For a regional locale, use the Android directory format, such as `values-b+pt+BR`.
2. Translate the contents of `string`, `string-array`, and `plurals` entries. Keep resource names, placeholders such as `%1$d`, and Android XML escaping. Skip entries marked `translatable="false"` and include the plural forms required by the language.
3. Add the BCP 47 tag to [locales_config.xml](app/src/main/res/xml/locales_config.xml). After rebuilding, the language appears in CherryPick and in Android's per-app language settings. Open a PR to contribute the translation.

### Credits and license

Thanks to [PixelLauncherEnhanced](https://github.com/Mahmud0808/PixelLauncherEnhanced) / Mahmud0808 for permission to use the files.
Thanks to [@anime_killer2009](https://t.me/anime_killer2009) and [Kostubet Topics](https://t.me/KostubetTopics) for their help.
iOS animation physics author: [@bazik1337](https://t.me/bazik1337).
See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for adaptation details.
License: [GNU GPL v3](COPYING).

### Support the project

[Support development through CloudTips](https://pay.cloudtips.ru/p/e6230fb4).
