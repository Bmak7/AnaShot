# AnaShot 0.8.0 for Android

Install **AnaShot-0.8.0-pilot.apk** on Android 7.0 or newer, including Android TV and Google TV. This build upgrades the existing pilot in place. Keep your previous installation to retain settings.

## What changed

- **Unified Stadium Broadcast Redesign (Phone, Tablet & Android TV)** — Redesigned dark broadcast UI across `COMPACT`, `MEDIUM`, `EXPANDED`, and 10-foot `TV` D-pad layouts with **Yesterday · Today · Tomorrow** date switching, a **Finished (`FT`)** match filter showing final scores, and seamless navigation across **Matches**, **Channels**, **Explore**, and **Replays**.
- **Sofascore Football Explore (`Explore` / `استكشف`)** — Universal bilingual (English & Arabic) search and curated discovery for **Clubs & National Teams**, **Players**, and **Championships**:
  - **Player Profiles**: Portrait, jersey/position, market value, age/height/foot, custom 6-axis **Attribute Radar** (`Shooting`, `Dribbling`, `Passing`, `Intensity`, `Defending`, `Stamina`), season & career statistics, recent match ratings, and transfer history.
  - **Club Profiles**: Stadium & capacity, coach, W/D/L form, active competitions, full squad grouped by position, upcoming & recent fixtures, league standings, and transfers.
  - **Championships Hub**: Defending title holder & record winners, season switcher, full standings tables, top players (`Goals`, `Assists`, `Rating`, `G+A`), matches, and historical **Champions** timeline.
  - **Interactive Match Center**: Tap any club crest, competition title, 2D tactical pitch player, lineup row, Player of the Match, or standings team inside Match Center to open its full profile.
- **Zero-Lag Drama Live & Instant Search** — Off-main-thread `O(1)` station indexing, background channel aggregation with a dynamic **Category Sub-Ribbon** (surfacing all ~2,000+ Drama Live channels across sports, Arabic, movies, news, and entertainment categories), debounced search, virtualized `LazyColumn` feeds, and GPU hardware-accelerated channel logos eliminate UI freezes.

## التغييرات

- **تصميم جديد متكامل للهاتف والأجهزة اللوحية وAndroid TV** — واجهة بث رياضية موحّدة متوافقة مع اللمس وجهاز التحكم عن بُعد (D-pad)، مع إمكانية التنقل بين مباريات **أمس واليوم وغداً** وعرض المباريات المنتهية والنتائج النهائية، وتنقل سلس بين **المباريات** و**القنوات** و**استكشف** و**الأرشيف**.
- **قسم استكشف عالم الكرة عبر Sofascore (`استكشف` / `Explore`)** — بحث شامل بالعربية والإنجليزية وتصفح سريع للأندية والمنتخبات واللاعبين والبطولات:
  - **ملف اللاعب**: الصورة، المركز والرقم، القيمة السوقية، العمر والطول والقدم المفضلة، **رادار القدرات السداسي**، إحصائيات المواسم والمسيرة، تقييمات آخر المباريات، وسجل الانتقالات.
  - **ملف النادي**: الملعب وسعته، المدرب، سلسلة النتائج الأخيرة، البطولات المشارك بها، قائمة اللاعبين كاملة حسب المراكز، المباريات القادمة والسابقة، جدول الترتيب، والانتقالات.
  - **مركز البطولات**: حامل اللقب والأكثر تتويجاً، اختيار المواسم، جداول الترتيب، أفضل اللاعبين (الهدافون، صناع اللعب، الأعلى تقييماً)، المباريات، و**سجل الأبطال التاريخيين**.
  - **ربط تفاعلي مع مركز المباراة**: اضغط على أي نادٍ أو بطولة أو لاعب في التشكيلة التكتيكية لفتح ملفه الكامل فوراً.
- **أداء فائق بدون تهنيج في Drama Live والبحث** — فهرسة القنوات والبحث في الخلفية مع شريط تصنيفات فرعي يعرض جميع قنوات Drama Live (~2000+ قناة بجميع فئاتها الرياضية والعربية والإخبارية والترفيهية)، وقوائم افتراضية سريعة وعرض شعارات القنوات بتسريع معالج الرسوميات (GPU).

## Verification

The package is `app.anashot.pilot`, version code 23. This build retains the development signing certificate used by previous pilots. The SHA-256 certificate fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`. Check the APK against `SHA256SUMS`. The source archive includes the app and shared code. [Provider source and notices](https://github.com/Bmak7/AnaShot-Providers/releases/tag/catalog-17) are distributed separately.
