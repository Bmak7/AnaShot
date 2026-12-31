# AnaShot 0.8.1 for Android

Install **AnaShot-0.8.1-pilot.apk** on Android 7.0 or newer, including Android TV and Google TV. This build upgrades the existing pilot in place. Keep your previous installation to retain settings.

## What changed

- **Direct Dailymotion Stream Extraction for Replays (`FootArchives`)** — Extracts playable adaptive HLS (`.m3u8`) and `.mp4` streams directly from Dailymotion archive embeds (`geo.dailymotion.com`, `dailymotion.com`, `dai.ly`) in parallel for both 1st and 2nd halves, playing natively inside ExoPlayer with full seeking, speed control, PiP, D-pad TV support, and zero web ads (keeping the web player as a backup option).
- **Player Portraits on Match Center Lineups** — Fixed player photos across the 2D tactical pitch, Starting XI, Substitutes, and Missing Players lists using GPU-cached top-framed circular portraits with overlaid shirt-number pills, gold captain (`C`) badges, and lime goal (`⚽`) indicators.

## التغييرات

- **تشغيل مباشر لفيديوهات Dailymotion في قسم الأرشيف (`FootArchives`)** — استخراج روابط الفيديو المباشرة (`HLS m3u8` / `MP4`) من مصادر Dailymotion للشوطين الأول والثاني وتشغيلها مباشرة داخل مشغّل التطبيق (ExoPlayer) بدون إعلانات مع التحكم الكامل بالتقديم والسرعة وجهاز التحكم لـ Android TV، مع إبقاء المشغّل البديل كخيار احتياطي.
- **إصلاح عرض صور اللاعبين في التشكيلة (Lineups)** — إظهار صور اللاعبين الحقيقية على الملعب التكتيكي ثنائي الأبعاد وفي قوائم التشكيلة الأساسية والبدلاء والغيابات مع رقم القميص وشارة القائد والأهداف.

## Verification

The package is `app.anashot.pilot`, version code 24. This build retains the development signing certificate used by previous pilots. The SHA-256 certificate fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`. Check the APK against `SHA256SUMS`. The source archive includes the app and shared code. [Provider source and notices](https://github.com/Bmak7/AnaShot-Providers/releases/tag/catalog-17) are distributed separately.
