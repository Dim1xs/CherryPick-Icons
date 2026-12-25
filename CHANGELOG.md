# Изменения

## v0.3.30

### Русский

- Док на планшете: плашка больше не «висит» выше иконок. `getIconBounds` для вертикальных элементов возвращает верх иконки по `paddingTop`, а рисуется иконка по центру ячейки; `DockMaterial.geometry` теперь строит плашку по реальному квадрату иконки (тот же размер, центр ячейки). Верх плашки на планшете стал 10 вместо −22 (в координатах OplusHotseat), низ остался 203 — плашка симметрична иконкам по вертикали.
- Горизонтальное положение плашки возвращено к исходному: центр по-прежнему `container.left + container.width/2` (x 1107…2285), плашка снова охватывает всю строку дока вместе с кнопкой всех приложений и разделителем.
- Для ручной подстройки остаются параметры разработчика «Положение блюра дока по вертикали» (`dock_blur_y`, ±120 dp) и «Высота блюра дока» (`dock_blur_height`, 50–200%).

### English

- Tablet dock: the plate no longer sits above the icons. For vertical items `getIconBounds` returns the icon top at `paddingTop`, while the drawable is drawn centred in the cell; `DockMaterial.geometry` now uses the real drawn icon square (same size, cell centre). On the tablet the plate top became 10 instead of -22 (OplusHotseat coordinates) with the bottom still at 203 — vertically symmetric around the icons.
- The horizontal position is back to the original: the centre is `container.left + container.width/2` again (x 1107...2285), so the plate covers the whole dock row including the All Apps button and divider.
- Manual tuning remains available in Developer options: "Dock blur vertical position" (`dock_blur_y`, ±120 dp) and "Dock blur height" (`dock_blur_height`, 50-200%).

## v0.3.28

### Русский

- Размер иконок, размер ячеек сетки и смещения рабочего стола снова работают на планшете: все эти хуки были жёстко ограничены портретной ориентацией (`ORIENTATION_PORTRAIT`), а планшетный лаунчер всегда работает в ландшафте (3392×2400, sw1079dp). Добавлена проверка `DesktopSizing.layoutAllowed`: портрет или экран с `smallestScreenWidthDp >= 600` (планшет). Телефоны в ландшафте по-прежнему не затрагиваются.
- Ограничение снято в `DesktopCells` (размер ячеек и иконок), `DesktopGeometry` (масштаб иконок через `calculateIconSizeByUxDesign`, отступы виджетов, смещение рабочего стола вниз) и `DesktopOffsets` (вертикальные смещения сетки, индикатора и дока).
- Проверено на планшете: после установки 0.3.28 и установки масштаба иконок 130% в логе появились строки `[DesktopGeometry] Native icon size 149 -> 194 px (130%)`, `Desktop icon size: 149 -> 160 px`, а скриншот подтвердил увеличенные иконки и ячейки.

### English

- Icon size, grid cell size and desktop offsets work on the tablet again: all these hooks were hard-gated to portrait (`ORIENTATION_PORTRAIT`), while the tablet launcher always runs in landscape (3392x2400, sw1079dp). Added `DesktopSizing.layoutAllowed`: portrait or a screen with `smallestScreenWidthDp >= 600` (tablet). Phones in landscape are still untouched.
- The gate was lifted in `DesktopCells` (cell and icon size), `DesktopGeometry` (icon scale via `calculateIconSizeByUxDesign`, widget paddings, desktop bottom shift) and `DesktopOffsets` (vertical offsets of grid, indicator and dock).
- Verified on the tablet: after installing 0.3.28 and setting the icon scale to 130%, the log showed `[DesktopGeometry] Native icon size 149 -> 194 px (130%)`, `Desktop icon size: 149 -> 160 px`, and a screenshot confirmed larger icons and cells.

## v0.3.27

### Русский

- На планшетном System Launcher 16.6.17 (Android 16) хук `drawInternal` для `OplusFastBitmapDrawable`/`FastBitmapDrawable` не вызывается, хотя `draw(Canvas)` вызывается (проверено счётчиками: 4196 вызовов `draw` 157×157 против 0 `drawInternal`). Из-за этого стекло получали только иконки, которые рисуются через `draw()`-хуки SpecialIconSupport (часы, 1×2, превью папок), а обычные иконки рабочего стола оставались нативными.
- Добавлен запасной путь: после 30 вызовов `draw(Canvas)` без единого вызова `drawInternal` модуль переключается на отрисовку материала на входе в `draw(Canvas)`, повторяя трансформации `FastBitmapDrawable.draw` (translate/scale) и дорисовывая бейдж и sub-layer. На сборках, где хук `drawInternal` работает (телефон 17.3.12), путь не включается.
- После переключения вызывается `invalidateActiveIcons()`, чтобы иконки перерисовались с материалом. Проверка на планшете: число пикселей нативной плашки (72,57,64) на скриншоте упало с ~254 650 до ~1 950 — иконки рабочего стола получили стекло.

### English

- On the tablet's System Launcher 16.6.17 (Android 16) the `drawInternal` hook for `OplusFastBitmapDrawable`/`FastBitmapDrawable` is never entered, while `draw(Canvas)` is (counters: 4196 `draw` calls for 157x157 drawables vs 0 `drawInternal`). Only icons drawn through SpecialIconSupport's `draw()` hooks (clock, 1x2, folder previews) got glass; ordinary workspace icons stayed native.
- Added a fallback: after 30 `draw(Canvas)` calls without a single `drawInternal` call, the module renders the material at the `draw(Canvas)` entry, replicating `FastBitmapDrawable.draw` transforms (translate/scale) and drawing the badge and sub-layer. Builds where the `drawInternal` hook works (phone 17.3.12) never enter this fallback.
- Switching calls `invalidateActiveIcons()` so the icons redraw with material. On the tablet the native plate colour (72,57,64) pixel count in a screenshot dropped from ~254650 to ~1950 — the workspace icons now have glass.

## v0.3.17

### Русский

- Изолированный стенд `tools/device-tests/PadIconStand.java` (запуск: `run_pad_icon_stand.py`): на телефоне через `app_process` без root и без установки планшетного лаунчера загружает его классы из `OplusPadLauncher.apk` и вызывает настоящий `IconGlassHook.drawMaterial`. Проверены software, hardware и hardware с owner-view (путь sampler). На CPH2691 материал с классом `OplusFastBitmapDrawable` из 16.6.17 отрисовался и заметно отличается от нативной иконки, то есть сам рендер и извлечение плашки исправны.
- Если плашка извлечена в потоке отрисовки после исчерпания бюджета отложенной подготовки, вид теперь один раз получает `postInvalidateOnAnimation` — раньше перерисовку после подготовки заказывал только фоновый worker.
- Сводка трейса разбита по классам drawable: число отрисовок, число материалов и число отсечённых `quickReject`. Новый ключ `warmup:blocked` показывает, что очередь фоновой подготовки ждёт указателей, прокрутки или запуска приложения.

### English

- Isolated stand `tools/device-tests/PadIconStand.java` (runner: `run_pad_icon_stand.py`): on the phone via `app_process`, without root and without installing the pad launcher, loads its classes from `OplusPadLauncher.apk` and calls the real `IconGlassHook.drawMaterial`. Software, hardware and hardware with an owner view (sampler path) were checked. On CPH2691 the material with the 16.6.17 `OplusFastBitmapDrawable` class rendered and clearly differs from the native icon, so the renderer and plate extraction are sound.
- When the plate is extracted on the draw thread after the deferral budget is exhausted, the view now gets one `postInvalidateOnAnimation`; previously only the background worker scheduled a repaint after preparation.
- The trace summary is split per drawable class: draw count, material count and quick-rejected draws. The new `warmup:blocked` key shows when the background preparation queue waits for pointers, scrolling or an app launch.

## v0.3.15

### Русский

- Трейс совместимости теперь записывает сборку модуля и PID процесса лаунчера. По отчёту сразу видно, загрузил ли лаунчер новую версию: LSPosed подключает код модуля при старте процесса, поэтому после обновления APK лаунчер нужно перезапустить (в CherryPick есть кнопка «Перезапустить лаунчер») или перезагрузить устройство.

### English

- The compatibility trace now records the module build and the launcher process id. A report therefore shows whether the launcher actually loaded the new build: LSPosed binds module code when the process starts, so the launcher must be restarted after an APK update (CherryPick has a "Restart launcher" action) or the device rebooted.

## v0.3.14

### Русский

- Бюджет фоновой подготовки иконок больше не сбрасывается при смене битмапа: он привязан только к самому drawable. Сборка, которая выдаёт новый битмап или новое поколение на каждую отрисовку, больше не может держать иконки нативными бесконечно.
- Добавлен общий предел в 400 отложенных подготовок за процесс: после него иконки извлекаются в потоке отрисовки, даже если drawable пересоздаётся на каждой отрисовке.
- Сводка трейса теперь показывает число различных drawable и общее число отложенных подготовок — по ней сразу видно, пересоздаёт ли прошивка иконки.

### English

- The background icon preparation budget no longer resets with the bitmap: it is bound to the drawable itself. A build that hands out a new bitmap or a new generation on every draw can no longer keep icons native forever.
- A process-wide cap of 400 deferred preparations was added; beyond it icons are extracted on the draw thread even when the drawable itself is recreated on every draw.
- The trace summary now reports the number of distinct drawables and the total number of deferrals, which shows directly whether the firmware recreates icons.

## v0.3.13

### Русский

- Отчёт с планшета показал точку отказа: иконки рабочего стола доходили до извлечения материала, но отдавались в фоновую подготовку и оставались там, поэтому рисовалась нативная иконка. Фоновая подготовка теперь может только отложить иконку: после двух отрисовок без готового битмапа плашка извлекается в потоке отрисовки.
- У очереди появился сторожевой таймер (3 с на зависшую задачу и захват, 2.5 с на незавершённый фоновый захват иконки), поэтому остановленный worker больше не оставляет все иконки нативными.
- Нативные morph-иконки (`IconFancyDrawable`, `fancyicon`) исключены из автоподключения к неизвестным классам: растянутые иконки 1x2 остаются под управлением OEM-аниматора, без второго материала.
- Новые строки трейса: `defer-budget`, `warmup-stall:prepare`, `warmup-stall:capture`, `prepare-failed`, `prepare-miss`, `capture-timeout`, `discover-native`.

### English

- The tablet report pinpointed the failure: desktop icons reached material extraction, were handed to background preparation, and stayed there, so the native icon was drawn. Background preparation may now only delay an icon: after two draws without a prepared bitmap the plate is extracted on the draw thread.
- The queue has a watchdog (3 s for a stuck job or capture, 2.5 s for an unfinished off-thread icon capture), so a stopped worker no longer leaves every icon native.
- Native morph icons (`IconFancyDrawable`, `fancyicon`) are excluded from unknown-drawable discovery, so stretched 1x2 icons keep their OEM animator without a second material.
- New trace lines: `defer-budget`, `warmup-stall:prepare`, `warmup-stall:capture`, `prepare-failed`, `prepare-miss`, `capture-timeout`, `discover-native`.

## v0.3.12

### Русский

- Подготовка к планшетному System Launcher 16.6.17 (OnePlus Pad 4, OxygenOS 16). Хуки иконок теперь устанавливаются первыми и независимо от необязательных адаптеров превью и перетаскивания: сбой последних больше не оставляет иконки без стекла, когда папки, док и виджеты уже оформлены.
- Если сборка лаунчера рисует иконки собственным классом `Drawable`, модуль разово подключается к его `draw(Canvas)` на рабочем столе и извлекает плашку общим путём. Неудачное извлечение возвращает нативную иконку.
- Добавлен ограниченный трейс совместимости (тег `CherryPickCompat`): версия лаунчера, найденные классы, класс иконок на рабочем столе, итог извлечения плашки и сводка каждые 240 отрисовок. Трейс передаётся в настройки модуля и входит в ZIP-отчёт диагностики. Подробности: [docs/pad-16.6.17-compat.md](docs/pad-16.6.17-compat.md).

### English

- Prepares for the tablet System Launcher 16.6.17 (OnePlus Pad 4, OxygenOS 16). Icon hooks install first and independently of the optional preview and drag adapters, so a failure there can no longer leave icons unstyled while folders, the dock and widgets already have glass.
- When a launcher build draws workspace icons with its own `Drawable` class, the module attaches once to that class's `draw(Canvas)` and extracts the plate through the common path. A failed extraction keeps the native icon.
- Adds a bounded compatibility trace (tag `CherryPickCompat`): launcher version, resolved classes, the desktop icon class, the plate extraction outcome, and totals every 240 draws. The trace is sent to the module settings and included in the ZIP diagnostics report. Details: [docs/pad-16.6.17-compat.md](docs/pad-16.6.17-compat.md).

## v0.3.11

### Русский

- Новый COUI на базе CPI-KBE-S от Kostubet. Переработаны «Главная», «Твики» и «О приложении». Добавлены поиск по твикам, три темы, выбор языка и инструкция для своих переводов. [Kostubet Topics](https://t.me/KostubetTopics)
- В Icons появились закреплённые вкладки «Дизайн», «Размытие» и «Другое». Вернулись настройки дизайна и исправлена прокрутка поверх ползунков.
- Добавлен режим Off для иконок и отдельный выбор оформления для списка приложений.
- Новая база виджетов из [OFlow](https://github.com/Kostubet/OFlow): стекло, тонировка текста и элементов, режим оформления для каждого виджета, Christmas и поддержка карточек ColorOS 16/17. Убраны лаги при листании, открытии приложений и долгом нажатии.
- Новая окантовка из OFlow: краевое освещение с настройкой силы, направления, ширины, мягкости и длины блика и отдельный чёрный контур для иконок, папок, виджетов и дока. Прежняя окантовка осталась в настройках разработчика.
- Перерисованы иконки раздела «Рабочий стол» и обновлена карточка на главной. Исправлен цвет текста кнопок в тёмной теме, снег интерфейса по умолчанию выключен.
- Сокращена повторная отрисовка интерфейса. Подготовка миниатюр папок перенесена в фон.

При включённых цветных точках уведомлений в ONextBox рабочий стол может дёргаться при перелистывании.

### English

- New COUI interface based on Kostubet's CPI-KBE-S. Redesigned Home, Tweaks, and About, with tweak search, three themes, a language picker, and a translation guide. [Kostubet Topics](https://t.me/KostubetTopics)
- Icons now has pinned Design, Blur, and Other tabs. Icon design controls are back, and vertical scrolling works over sliders.
- Added an Off mode for icons and a separate app drawer styling selector.
- New widget engine from [OFlow](https://github.com/Kostubet/OFlow): glass, text and element tinting, per-widget styling mode, Christmas, and ColorOS 16/17 card support. Fixed lag when swiping, opening apps, and long-pressing widgets.
- New edge from OFlow: edge lighting with adjustable strength, direction, width, softness, and highlight length, plus a separate black outline for icons, folders, widgets, and the dock. The previous edge is still available in Developer settings.
- Redrawn Desktop section icons and refreshed the Home card. Fixed button text contrast in the dark theme; interface snow is now off by default.
- Reduced redundant UI rendering and moved folder thumbnail preparation off the main thread.

Home screen scrolling may stutter when Colorful notification dots are enabled in ONextBox.

## v0.3.3

### Русский

Экспериментальное обновление. Изменения с v0.3.273.

- Новый режим стекла Christmas.
- Анимированный снег на иконках.
- Переработаны навигация и настройки COUI.
- Оптимизирована отрисовка при участии @younboi.

### English

Experimental update. Changes since v0.3.273.

- New Christmas glass mode.
- Animated snow on icons.
- Redesigned COUI navigation and settings.
- Rendering optimizations with help from @younboi.

## v0.3.281 Beta

### Русский

- Новый материал Christmas для иконок, папок, дока и виджетов. Настраиваются иней, трещины, цвет льда и преломление.
- Во всех материалах доступно свечение Bloom с настройками силы, распространения и слоя.
- Настройки оформления объединены в Auto. В Appearance можно сохранять, импортировать и экспортировать пресеты с превью рабочего стола.

### English

- Added Christmas glass for icons, folders, the dock, and widgets, with adjustable frost, cracks, ice color, and refraction.
- Bloom is available in all materials, with adjustable intensity, spread, and layer selection.
- Consolidated appearance settings into Auto. Appearance now saves, imports, and exports presets with home screen previews.

## v0.3.273 Beta

### Русский

- Живое размытие дока работает при открытии и закрытии приложений. Частота обновления настраивается до 60 FPS.
- Усилено преломление у краёв виджетов. В настройках виджетов можно включить отдельный профиль Kyant. Обновлена поддержка виджетов погоды.
- Добавлен редактор размера и смещения логотипов с поиском, групповым сбросом и пресетом сообщества. В Custom можно отдельно настроить цвета фона и логотипа.
- Добавлены прозрачные мини-иконки Color only с плавным переходом в маленьких папках и экспериментальный переключатель оптимизации папок.

### English

- Live dock blur stays active when apps open and close. The update rate is adjustable up to 60 FPS.
- Stronger refraction around widget edges, with an optional dedicated Kyant profile. Improved weather widget support.
- Added a per-app logo size and position editor with search, batch reset, and a community preset. Custom has separate background and logo colors.
- Added translucent Color only icons with smooth transitions in small folders and an experimental folder optimization toggle.

## v0.3.255 Beta

### Русский

- Прозрачные папки получили подсветку кромки и общий с иконками радиус размытия в Auto.
- В Auto вернулись подробные настройки размытия, тона и преломления. Исправлено преломление по краям маски.
- Фотовиджеты могут сохранять светлые детали непрозрачными.
- Снижены накладные расходы отрисовки. APK занимает около 19 МиБ.

### English

- Clear folders now have edge highlights and share the icon blur radius in Auto.
- Restored detailed Auto blur, tone, and refraction controls. Fixed refraction along mask edges.
- Photo widgets can keep light details opaque.
- Reduced rendering overhead. The APK is about 19 MiB.

## v0.3.254 Beta

### Русский

- Обновлён интерфейс COUI и добавлен каталог компонентов.
- Исправлен свайп в больших папках и сброс раскладки после разблокировки.
- В Auto работают настройки размытия и преломления. Обычные папки по умолчанию прозрачные, можно выбрать покраску под иконки.
- Добавлена яркость для пипетки Tinted и отдельный цвет логотипов в настройках разработчика.

### English

- Updated the COUI interface and added a component catalog.
- Fixed swiping in large folders and layout resets after unlocking.
- Auto blur and refraction controls now apply. Regular folders default to clear glass and can match the icon tint.
- Added brightness to the Tinted color picker and a separate logo color override in developer settings.

## v0.3.241 Beta

### Русский

- Новый интерфейс настроек с предпросмотром и отдельными переключателями для функций рабочего стола.
- Режимы иконок Default, Dark, Clear и Tinted, автоподбор оттенка из обоев и меню Customize прямо в лаунчере. По умолчанию включены Auto Tinted и Auto для дока.
- У Customize постоянный фон Liquid Glass с лёгким серым оттенком и мягким размытием. Тема устройства и материал рабочего стола не меняют оформление панели.
- Стекло для виджетов часов и погоды, улучшения размытия и экспериментального музыкального островка.
- Переход на LSPosed API 102. После обновления нужен перезапуск лаунчера. Анимации приложений выключены по умолчанию и пока не тестировались на ColorOS 16.

### English

- Redesigned settings with previews and separate switches for home screen features.
- Default, Dark, Clear and Tinted icons, automatic wallpaper-based tint, and a Customize menu in the launcher. Auto Tinted and Dock Auto are selected by default.
- Customize always uses a translucent Liquid Glass backdrop with a light gray tint and gentle blur, independent of the device theme and home screen material.
- Glass for clock and weather widgets, plus improvements to blur and the experimental music island.
- Migrated to LSPosed API 102. Restart the launcher after updating. App animations are off by default and haven’t been tested on ColorOS 16 yet.

## 0.2.90-dev — родные углы, режим «Только цвет» и новое меню

- Обычные папки используют сохранённый родной контур GPU; мультипапки обрезаются родным векторным контуром на конечном Canvas, без второй скруглённой альфа-маски. Исправление углов подтверждено пользователем на 17.5.4.
- Третий режим «Только цвет»: иконки без захвата фона и преломления, с сохранением перекраски и окантовки. Для папок вместе с мультипапками и отдельно для дока можно выбрать собственное стекло. Переключение режима обновляет записанные иконки.
- Меню по умолчанию использует стандартные переключатели и карточки с полным названием и описанием. В разделах папок и дока явно выбирается «Как у иконок» / «Настроить отдельно». Убраны лишние уровни раскрытия и постоянно видимые кнопки сброса.
- В Visual position editor добавлены независимые ширина и высота ячеек 80–120%, с изменением родных метрик, сохранением центра сетки и предварительным просмотром. Размер иконок применяется также к доку. Проверка этих двух функций на устройстве остановлена по просьбе пользователя; окончательная проверка перетаскивания ещё нужна.
- Исправлена регистрация поверхностей, ожидающих первые обои, чтобы они получали событие готовности. Убран повторный запуск статичного окна от позднего первого буфера анимации. При долгом нажатии сохраняется исходная подложка дока/папки.
- Release APK, lint и 80 unit-тестов прошли. Контракты проверены на шести APK лаунчеров, включая 64 отрицательных случая на пяти уникальных APK. Изолированные проверки на устройстве подтвердили геометрию масок, сохранение родного clip и независимость стекла папок от иконок.

## 0.2.80-dev — плавное опережение и независимое положение элементов

- Тестовый тумблер «Плавное опережение свайпа» в режиме разработчика, по умолчанию OFF. Сглаживается скорость предсказания, а не фактическое положение фона: горизонт опережения не растёт при 30 FPS. Отдельного цикла 120 Гц нет; затухание опережения использует выбранную частоту материала. Переходы масштаба, вертикальные движения и возврат из приложения сбрасывают предсказание.
- При передаче возвращённой иконки снимается удержанный статичный/смешанный эффект и один раз перестраивается эффект для окончательных координат. Ранее совпадающий crop мог оставить старый blend на узле. Это исправление найденного пути рассогласования; визуальное устранение пользовательского рывка на устройстве ещё не подтверждено.
- В «Конструктор рабочего стола → Размеры и отступы → Положение по вертикали» добавлены независимые смещения сетки, индикатора страниц и дока от −120 до +120 dp. 0 сохраняет исходное положение лаунчера. Сохраняются анимационные translationY, учитывается вложенность элементов, смещение не накапливается при повторном layout.
- Release-сборка, lint и 75 unit-тестов прошли. Контракты всех шести APK проверены локально, включая 41 отрицательный случай на пяти уникальных APK; ресурсы workspace/hotseat/page_indicator есть во всех шести. APK собрана, без установки и проверки на телефоне по просьбе пользователя.

## 0.2.79-dev — пассивная диагностика пропусков кадров

- Удалён постоянный хук FrameJank на Choreographer: счётчик смешивал события UI и OEM-потоков и мог выполнять сортировку, форматирование и синхронную запись лога в UI. Это устранение лишней работы, а не подтверждённое исправление пользовательского лага.
- ZIP отчёта может включать `performance/frames.pftrace` с контрольной суммой, если для отладки заранее включена пассивная системная запись. Отчёт завершает только проверенный процесс этой записи; сам запись не запускает. Без неё обычные логи и APK продолжают собираться.
- Скрипт `tools/device-tests/passive_frames.py` включает ограниченный 16 МиБ буфер FrameTimeline на 30 минут без видео, жестов и открытия приложений. Нужен ADB/root; на устройстве пользователя проверено сохранение трассы. Обычные пользователи автоматически запись не получают.

## 0.2.78-dev — эксперимент цветного свечения дымки

- Отдельный выключенный по умолчанию тумблер «Дымка: цветное свечение · тест» в режиме разработчика. Усиливает цвет светлых участков уже размытого фона и углубляет тени; при выключении сохраняется прежняя дымка.
- Использует единственную существующую выборку материала: без дополнительных текстур, проходов размытия и таймеров обновления. Это приближение свечения, а не отдельный пространственный bloom; при нулевом размытии широкого ореола нет. Нулевая дополнительная стоимость GPU не заявляется.
- Исправлен слишком высокий порог первой попытки 0.2.77, который почти не срабатывал после затемнения стекла. Эксперимент не относится к исправлению микролага закрытия.

## 0.2.76-dev — возврат прежней дымки

- По запросу возвращена исходная iOS-дымка из 0.2.64: GPU/CPU-обработка и подписи переключателя. Удалены новые соседние выборки бликов и связанное с дымкой изменение формы преломления. Исправления геометрии дока и оптимизации возврата сохранены.

## 0.2.75-dev — диагностика и сокращение работы при возврате

- Убрана конкуренция UI с отдельным GPU-кэшем летящего материала; поиск методов передачи поверхности подготовлен заранее. В повторном замере передача иконки занимала до 0,451 мс, восстановление её материала — до 0,072 мс.
- Временное удержание статичного блюра начинается с первого закрывающего буфера. Сохранены 120 мс удержания и 100 мс перехода к лайв.
- Снимок статичных обоев закрепляется после остановки рабочего стола; после временного захвата разблокировки запрашивается окончательный снимок. Это закрывает путь сохранения промежуточного масштаба в кэше.
- У фотокарточек убраны повторные обращения к одним данным и построение неиспользуемого векторного контура при готовой родной маске.
- Прошли 70 unit-тестов, release-сборка, lint и пиксельные контракты на устройстве. Микролаг после закрытия остаётся открытым; подробности и ограничения замеров — в [отчёте](docs/performance/PERFORMANCE-2026-11-10-275.md).

## 0.2.67-dev — кандидат для ручной проверки

- Полностью удалён эксперимент плавного слежения 0.2.65–0.2.66: тумблер, IPC-ключ, класс удерживаемого входа и фабрика его линзы. Прежняя ограниченная выборка с опережением свайпа сохранена.
- В разработчике добавлен выключенный по умолчанию эксперимент «Статичный блюр в анимациях»: удержание 120 мс и возврат к лайв за 100 мс. События открытия, возврата и разблокировки запускают короткое окно; повторные callback фокуса не должны запускать его заново. Нативные трансформации не останавливаются.
- Для летящего закрывающегося материала сохраняется отдельный RenderNode первого кадра; в период удержания не отправляются новые буферы. После удержания статичный и текущий материалы смешиваются с дополняющими весами через PLUS, чтобы не удваивать альфу маски. Оптические узлы статичного кадра отделены от изменяемого кэша лайв-материала.
- У видимых workspace-сэмплов эффект удерживается и смешивается с текущим; при изменении материала устаревшая маска не удерживается. Незаметность переключения и устранение лагов ещё не подтверждены.
- На больших радиусах дока ослаблено преломление в углах без ограничения выбранного радиуса. GPU/CPU-формулы согласованы.
- Мягкое стекло теперь рассеивает яркие области четырьмя соседними выборками в существующем проходе. Это пять выборок вместо одной при включённом эффекте; отдельного blur-прохода и фиксированного углового оверлея нет.
- Визуальные проверки остаются пользователю.

## 0.2.66-dev — кандидат для ручной проверки

- «Плавное слежение блюра» теперь удерживает входной RenderNode и меняет его масштаб/смещение. Эффект линзы и маски не пересоздаётся для каждого изменения координат; содержимое обновляется по выбранному FPS. При недоступности нового пути используется прежняя ограниченная выборка с опережением. Эксперимент остаётся выключенным по умолчанию. Изменения свойств всё ещё следуют кадрам интерфейса; энергопотребление без замера не подтверждено.
- В мягком стекле убраны фиксированные угловой блик и тень. Осветляются только светлые части уже размытого входа, без дополнительных выборок текстуры и blur-проходов. Убран угловой veil и при сочетании с экспериментальной Liquid-оптикой.
- Преломление дока использует нормаль к закруглённому прямоугольнику с фактическим радиусом настроек, включая нулевой. Прежний минимум 20% для этой линзы отключён; геометрия линз папок сохраняется.
- В пути полёта создание/присоединение GPU-производителя вынесено из общей блокировки. После создания повторно проверяется актуальность записи; устаревший производитель освобождается.
- Запись анимационных диагностик в синхронный LSPosed-лог вынесена в ограниченную фоновую очередь. Logcat остаётся доступным. Полное устранение задержки закрытия не подтверждено; проверяет пользователь.

## 0.2.65-dev — кандидат для ручной проверки

- В режиме разработчика добавлено «Плавное слежение блюра»: координаты GPU-выборки могут обновляться с частотой экрана независимо от частоты захвата обоев. Опережение свайпа при этом выключается. Эксперимент по умолчанию выключен; обновление эффектов чаще может увеличить нагрузку GPU.
- При возврате иконки удалены повторная подготовка корня папки и немедленный пересчёт перед повторным пересчётом в pre-draw. Готовый материал сохраняется, если его входы совпадают; изменившийся материал получает актуальные координаты на первом видимом кадре. Это устраняет лишнюю работу, но не подтверждает полного устранения микролагов.
- Переключатель iOS-дымки заменён на «Мягкое стекло»: широкий направленный краевой блик и тень, слабее преломление в центре Liquid Glass. Используются существующий проход отделки и прежнее число выборок текстуры; дополнительных захватов или blur-проходов нет. CPU-путь синхронизирован с GPU-формулами. По умолчанию выключено.
- Визуальные проверки и сравнение плавности выполняет пользователь.

## 0.2.64-dev — кандидат для ручной проверки

- Восстановлено опережение выборки фона на один шаг при горизонтальном свайпе рабочего стола. Оно ограничено иконками и папками рабочего стола, отключается при остановке и не повышает установленный лимит FPS. Масштабирование и скачки координат не экстраполируются.
- В системный редактор выбранная сохранённая тема передаётся с `inUse=false`, чтобы OEM-согласование не заменяло её текущей темой. Повторный запуск очищает прежний экран редактора.
- Итоговую проверку на телефоне выполняет пользователь. Фоновое применение темы и круговая смена палитры остаются отдельными незавершёнными задачами.

## 0.2.63-dev — навигация, папки и профили обоев

- Три вкладки с плавающей нижней панелью: главная информация, категории модуля и настройки приложения. Цветную пилюлю можно перетаскивать; после отпускания она плавно встаёт на ближайшую вкладку и открывает её. Добавлены переходы, история и возврат жестом Back.
- Перезапуск лаунчера закреплён слева на всех экранах вкладки «Модуль».
- В разделе «Обои» добавлены отдельно включаемые профили оформления и карусель сохранённых системных тем ColorOS. Активная тема располагается по центру; для других доступны копирование сохранённого оформления и переход к родному редактору темы для применения. Каталог и миниатюры ColorOS требуют root; на других прошивках используется системный выбор обоев и доступные live-сервисы.
- Фоновое применение полной темы и круговая смена палитры CherryPick ещё не реализованы. Повторное узнавание переустановленного живого видео не гарантируется.
- Контур папок учитывает нативные параметры закругления OEM; исключён прямоугольный Outline от ColorDrawable. Мультипапки используют нативный clip и доступный контур заливки. Окончательное совпадение радиусов на всех прошивках не подтверждено.
- Захват всей сцены при удержании перенесён в экспериментальный тумблер, по умолчанию выключенный. Обычный drag preview сохраняет контекст исходного дока или папки.
- Прошли 65 unit-тестов, release-сборка, lint и 13 групп контрактов на шести APK с 36 отрицательными проверками. Навигация, перетаскивание пилюли и запуск родного редактора проверены на устройстве с лаунчером 17.5.4; другие лаунчеры не устанавливались.
- Отставание блюра при свайпах и лаги выхода остаются открытыми задачами. Подробности — в [отчёте](docs/performance/PERFORMANCE-2026-11-09-263.md).

## 0.2.62-dev — эксперименты с нагрузкой при возврате

- В настройках разработчика добавлены два независимых переключателя: компактный буфер эффектов дока и повторное использование статичных обоев по системному ID. По умолчанию оба выключены; вне режима разработчика не применяются. Качество материала и общий лимит FPS не снижены.
- Обновление дока и композита иконок привязано к изменениям обоев, геометрии и настроек. Пересборка полного композита откладывается до окончания перехода; незавершённая загрузка новых обоев не считается готовым обновлением.
- Геометрия, настройки и смена статичного фона применяются сразу, независимо от ограничения обновлений живых обоев. Сохранена повторная отрисовка дока, если предыдущая запись пришлась на нулевую прозрачность.
- Повторно используются матрицы слоя дока, восстановление иконок выполняется реже, отложенное обновление материала привязано к кадру. Экстраполяция области фона не применяется.
- Добавлена диагностика интервалов CPU-кадров. Она не измеряет завершение GPU и не заменяет FrameTimeline.
- Прошли 59 unit-тестов, release-сборка, lint, 12 групп статических контрактов для шести APK и 25 отрицательных проверок контрактов. Лаунчеры из набора не устанавливались.
- Лаги при выходе не считаются устранёнными: небольшое сравнение с включёнными экспериментами показало меньше GPU-пропусков, но пропуски остаются. Методика и ограничения — в [отчёте](docs/performance/PERFORMANCE-2026-11-09-262.md).

## v0.2.47 Beta → 0.2.61-dev

Основа этого исторического сравнения — [v0.2.47 Beta](https://github.com/immorgue/CherryPick-Icons/releases/tag/v0.2.47).
Полный диапазон исходников: [v0.2.47…b3fb6ba](https://github.com/immorgue/CherryPick-Icons/compare/v0.2.47...b3fb6ba).

### Новое

- Редактор рабочего стола из PR #2: предпросмотр сетки 4–6 столбцов и 5–8 строк перед применением, настройка размера иконок, отступов и вертикального положения содержимого. Перестройка использует нативный механизм лаунчера; добавлены проверки размещения и защита элементов от удаления при переносе.
- В режиме разработчика — отдельный переключатель ограничения блюра возвращающейся иконки до 30 FPS. Он независим от лимита миниатюр папок.
- Экспериментальная оптика Liquid Glass с резким исходным фоном и свечением вынесена в отдельный тумблер режима разработчика, выключенный по умолчанию. Редактор рабочего стола от него не зависит.
- Кнопка баг-репорта создаёт ZIP с логами, настройками, сведениями об устройстве и APK установленного поддерживаемого лаунчера, включая split APK и контрольные суммы.
- Обычные неподнятые иконки дока, папок и мультипапок учитывают материал подложки под ними в GPU-отрисовке.
- Док плавно появляется при добавлении первой иконки и исчезает после удаления последней: 180 мс, прозрачность и небольшой масштаб. Быстрое обратное действие разворачивает текущую анимацию.

### Исправления и оптимизация

- Переработаны анимации открытия и возврата приложений, в том числе при быстрых чередованиях. Матрица и положение поверхности публикуются вместе; пружинный отскок больше не принимается за новое открытие.
- Возвращённая иконка получает актуальную область фона перед отключением летящего слоя. На поддерживаемой системе удаление этого слоя синхронизировано с заменяющим кадром рабочего стола.
- Для длинных мультипапок сохранены нативные пропорции и контур, улучшено соответствие закруглений. Убраны лишняя растянутая подложка и повторная отрисовка полупрозрачного края. Контур обычной папки 2×2 не заменяется.
- Усилена защита от исчезновения содержимого мультипапки при замене или освобождении исходной bitmap-обёртки. Исправлено двойное применение матрицы, из-за которого фон мог увеличиваться и смещаться.
- При внутреннем перелистывании закрытой большой папки обновляется область блюра, включая финальный кадр после остановки.
- Устранено двойное ограничение FPS летящего материала. Переиспользуются GPU-производители, сцены, маски и записанные материалы; сокращены повторные обходы иконок при возврате.
- При включённой оптимизации миниатюр отключается их преломление, сохраняются блюр и лимит до 30 FPS с учётом меньшего общего лимита.
- Док можно расширять сильнее; предел отступов поднят до 150%. Подложка сохраняет центрирование относительно ряда иконок и рисуется вне ограничений размера hotseat.
- Исправлены обновление дока после смены обоев и закрепление старой текстуры, пока новые обои ещё загружались. В покое статичный фон дока не пересчитывается.
- Убраны повторные GPU-снимки дока при свайпе. В одинаковом сценарии четырёх свайпов их количество снизилось с 328 до 0; координаты закреплённой текстуры больше не зависят от прокрутки страницы.

### Совместимость и проверка

- Обновлены адаптеры старого фона дока, legacy-полёта, редактора, геометрии и оформления иконок для семейств 16.x, 17.3 и 17.5, включая обфусцированные API 17.5.
- Проверены все шесть APK из набора: ColorOS 17 Global/China, Realme UI 16 China, OxygenOS 16 и 17.5. Два файла 17.5 побайтово совпадают: всего пять уникальных APK.
- Для 0.2.61 проходят 12 групп статических контрактов, 56 unit-тестов, release-сборка, lint и отдельные GPU-проверки. Добавлены 25 отрицательных проверок обязательных полей и методов.
- На устройстве проверялся системный лаунчер 17.3.12; остальные APK исследованы локально, без установки. Статический аудит не равнозначен проверке каждой прошивки. Изменения не означают гарантированные 120 FPS во всех сценариях.
