# CodeAssist for Windows

The desktop IDE is the same code as the Android app, built as a self-contained Windows program. It bundles its own
Java runtime and its own Android toolchain (`android.jar`, the desugar stubs and a host `aapt2`, with D8 and
apksigner running in-process), so it needs no JDK, no Android Studio and no Android SDK on the machine.

## What a release contains

| File | What it is |
| --- | --- |
| `CodeAssist-<version>-windows-x64-setup.exe` | Installer (Inno Setup). Installs per user, adds a Start-menu shortcut and associates `.caproj` project packages. |
| `CodeAssist-<version>-windows-x64.msi` | MSI installer, for a managed deployment. Same payload as the `.exe`. |
| `CodeAssist-<version>-windows-x64-portable.zip` | The app folder itself, with `CodeAssist.exe` inside. Unzip anywhere and run it; nothing is installed. |
| `CodeAssist-<version>-source.zip` | The source tree the binaries were built from. |
| `SHA256SUMS.txt` | Checksums for everything above. |

Windows on ARM64 is built on a best-effort basis (`*-windows-arm64-*`). Google publishes no ARM64 `aapt2`, so the
packaged toolchain is the x64 one, which Windows runs under emulation.

## Supported versions

- Windows 10 1809 or later, Windows 11. x64.
- Windows 11 on ARM64: experimental, see above.
- Windows 7/8.1 are not supported: the bundled runtime is a modern JDK, and Skiko (Compose's renderer) needs a
  Direct3D 12-capable stack.

## Install, portable and uninstall

1. Run `CodeAssist-<version>-windows-x64-setup.exe` and follow the wizard. It installs into
   `%LOCALAPPDATA%\CodeAssist` for the current user, so no administrator prompt appears.
2. Or unzip the portable build and run `CodeAssist.exe` from the folder. To keep that copy's projects, settings and
   logs beside itself (a USB stick, a second machine), create an empty file named `codeassist.portable` next to
   `CodeAssist.exe`: the app then uses `data\` in that folder instead of `%USERPROFILE%\.codeassist`.
3. Uninstall from **Settings → Apps → Installed apps → CodeAssist**, or run the uninstaller the wizard placed in the
   installation folder. Projects are **not** deleted: they live in your user folder (below).

## Command line

`CodeAssist.exe` accepts the same arguments from a shortcut, from Explorer ("Open with", a folder dropped on the
executable) or from a terminal:

```
CodeAssist [options] [project-folder]

  project-folder           Open the CodeAssist project in that folder, or adopt it
                           when it is a Gradle/Android project.
  --open <folder>          The same, stated explicitly.
  --import <folder>        Import the folder as a new project even if it is not
                           a CodeAssist project yet.
  --projects-root <folder> Use a different folder for the project list.
  --lang <tag>             Run the interface in this language (ar, fr, pt-BR…)
                           instead of the Windows display language.
  --diagnostics [--out <file>]
                           Write a diagnostics report and exit.
  --no-single-instance     Start a second IDE instead of handing the request to
                           the one already running.
  --version, -v            Print the version and exit.
  --help, -h, /?           Print this text and exit.
```

Only one IDE runs per user. A second launch sends its folder to the running instance, which brings its window to the
front and opens it there; the second process exits immediately. The handshake is a loopback socket with a token kept
in `%USERPROFILE%\.codeassist\desktop-instance.token`, so another local account cannot drive your IDE.

Double-clicking a `.caproj` project package opens its import preview.

## Where the data lives

| Path | Contents |
| --- | --- |
| `%USERPROFILE%\.codeassist\projects` | One workspace folder per project. |
| `%USERPROFILE%\.codeassist\logs` | `codeassist.log` (rotated at 4 MB, five files kept), `diagnostics-*.txt`, `crash-*.log`. |
| `%USERPROFILE%\.codeassist\desktop-window.properties` | Window size, position and maximized state. |
| `%USERPROFILE%\.codeassist\prefs.properties` | Settings: theme, editor, AI and the rest. |

A portable copy with `codeassist.portable` beside `CodeAssist.exe` uses `data\` in its own folder instead.
`CODESASSIST_HOME` overrides both, which is what a script or a test run uses.

## Logs and diagnostics

A launch from Explorer has no console, so the IDE writes everything it logs to
`%USERPROFILE%\.codeassist\logs\codeassist.log`. The in-app **Logs** screen shows the same records live.

When something goes wrong, produce a report:

```powershell
& "$env:LOCALAPPDATA\CodeAssist\CodeAssist.exe" --diagnostics
```

That writes `%USERPROFILE%\.codeassist\logs\diagnostics-<timestamp>.txt`, refreshes `diagnostics-latest.txt` next to it,
and opens the logs folder in Explorer — the packaged program is a GUI application, so a path printed to a console
would not be visible. The report contains the version, OS and JVM, the paths in use, the monitors, memory and the last
400 log records. An uncaught crash writes the same report to `crash-<timestamp>.log` and shows a dialog with the path.

## Building from source on Windows

Requirements:

- JDK 25 (Temurin or the JetBrains Runtime). The Gradle daemon downloads its own JBR 21 for packaging.
- The Android SDK (only to *configure* the build; the packaged app does not use it): platform 36, build-tools 36.0.0.
- Inno Setup 6 (`choco install innosetup`) for the `.exe` installer.

```powershell
# from the repository root, with local.properties holding sdk.dir=...
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-25"

.\gradlew.bat :ide-desktop:test
.\gradlew.bat :ide-desktop:packageExe :ide-desktop:packageMsi :ide-desktop:createDistributable
```

Outputs:

- `app\ide-desktop\build\compose\binaries\main\exe\CodeAssist-<version>.exe`
- `app\ide-desktop\build\compose\binaries\main\msi\CodeAssist-<version>.msi`
- `app\ide-desktop\build\compose\binaries\main\app\CodeAssist\` (the portable app image, with `CodeAssist.exe`)

`jpackage` cannot cross-build, so a Windows installer can only be produced on Windows. The
[`.github/workflows/desktop.yml`](../.github/workflows/desktop.yml) workflow does exactly the steps above on
`windows-latest` (and `windows-11-arm` for ARM64), runs the desktop unit tests, builds an APK with the packaged
runtime while every Android SDK location is hidden, and attaches the results to a release.

To cut a release: publish a GitHub release whose tag starts with `v` (`v3.50.0`). The workflow reads the version from
that tag and attaches the installers, the portable archive, the checksums and the source archive. It can also be run
manually from **Actions → Desktop → Run workflow**, with an optional version override.

## Arabic and right-to-left

The UI ships an Arabic translation (`values-ar`, `backend-ar.json`) with the IBM Plex Sans Arabic family bundled, so
the interface and the code stay legible side by side. The interface follows the Windows display language, and Arabic
switches the layout direction to RTL for the whole app: navigation, drawers, icon mirroring and the editor's chrome all
follow `LocalLayoutDirection`. English and the other bundled languages are unaffected.

Windows set to English can still run the Arabic interface: `CodeAssist.exe --lang ar` (or `--lang ar-SA`) sets the
locale before the first frame, so the text and the direction both change. Put the flag in a shortcut's target to make
it permanent:

```powershell
$shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut("$env:USERPROFILE\Desktop\CodeAssist (العربية).lnk")
$shortcut.TargetPath = "$env:LOCALAPPDATA\CodeAssist\CodeAssist.exe"
$shortcut.Arguments = "--lang ar"
$shortcut.Save()
```

## Updating

The `.exe` and `.msi` installers carry a stable upgrade UUID, so a newer installer replaces the installed version in
place. Projects, settings and logs live outside the installation folder and survive the update. The portable build is
updated by replacing the folder.

---

## العربية

نسخة سطح المكتب لنظام Windows مبنية من الشيفرة نفسها التي يبنى منها تطبيق أندرويد، وتُوزَّع كبرنامج مستقل تمامًا.
تحتوي على بيئة Java خاصة بها وأدوات أندرويد مدمجة (`android.jar` و`aapt2` وD8 وapksigner)، فلا تحتاج إلى تثبيت
JDK أو Android Studio أو Android SDK.

### ما تحتويه الحزمة

| الملف | الوصف |
| --- | --- |
| `CodeAssist-<version>-windows-x64-setup.exe` | مثبّت رسومي (Inno Setup) يثبّت للمستخدم الحالي ويضيف اختصارًا في قائمة ابدأ ويربط ملفات `.caproj`. |
| `CodeAssist-<version>-windows-x64.msi` | مثبّت MSI للنشر المُدار، بالمحتوى نفسه. |
| `CodeAssist-<version>-windows-x64-portable.zip` | النسخة المحمولة: مجلد التطبيق وفيه `CodeAssist.exe`. فك الضغط وشغّله دون تثبيت. |
| `CodeAssist-<version>-source.zip` | الشيفرة المصدرية التي بُنيت منها الملفات. |
| `SHA256SUMS.txt` | بصمات التحقق لكل الملفات. |

نسخة ARM64 تجريبية: لا تنشر Google أداة `aapt2` لمعمارية ARM64، لذلك تُستخدم نسخة x64 عبر المحاكاة في Windows.

### المتطلبات

- Windows 10 (إصدار 1809 فأحدث) أو Windows 11، معمارية x64.
- Windows 7 و8.1 غير مدعومين؛ بيئة التشغيل الحديثة وSkiko يحتاجان إلى Direct3D 12.

### التثبيت والنسخة المحمولة والإزالة

1. شغّل ملف `setup.exe` واتبع المعالج؛ يثبّت في `%LOCALAPPDATA%\CodeAssist` دون صلاحيات مدير.
2. أو فك ضغط النسخة المحمولة وشغّل `CodeAssist.exe` منها. ولإبقاء مشاريع تلك النسخة وإعداداتها وسجلاتها بجانبها
   (ذاكرة USB أو جهاز آخر) أنشئ ملفًا فارغًا باسم `codeassist.portable` بجوار `CodeAssist.exe`، فيستخدم التطبيق
   المجلد `data\` داخلها بدل `%USERPROFILE%\.codeassist`.
3. للإزالة: الإعدادات ← التطبيقات ← التطبيقات المثبتة ← CodeAssist. لا تُحذف المشاريع لأنها محفوظة في مجلد المستخدم.

### سطر الأوامر

```
CodeAssist [الخيارات] [مجلد المشروع]

  --open <مجلد>            فتح مشروع CodeAssist أو تبنّي مشروع Gradle/أندرويد.
  --import <مجلد>          استيراد المجلد كمشروع جديد.
  --projects-root <مجلد>   تغيير مجلد قائمة المشاريع.
  --lang <رمز>             تشغيل الواجهة بهذه اللغة (ar أو fr) بدل لغة عرض Windows.
  --diagnostics [--out <ملف>]  كتابة تقرير تشخيص والخروج.
  --no-single-instance     تشغيل نسخة ثانية بدل تسليم الطلب للنسخة العاملة.
  --version                طباعة الإصدار.
  --help                   عرض المساعدة.
```

لا يعمل إلا IDE واحد لكل مستخدم: التشغيل الثاني يسلّم مسار المشروع إلى النسخة العاملة ويغلق نفسه، فتظهر النافذة
وتفتح المشروع. الاتصال محلي عبر منفذ loopback مع رمز تحقق محفوظ في `%USERPROFILE%\.codeassist\desktop-instance.token`.

### مواقع البيانات

| المسار | المحتوى |
| --- | --- |
| `%USERPROFILE%\.codeassist\projects` | مجلد عمل لكل مشروع. |
| `%USERPROFILE%\.codeassist\logs` | `codeassist.log` (يدور عند 4 ميجابايت، ويُحتفظ بخمسة ملفات)، وتقارير `diagnostics-*` و`crash-*`. |
| `%USERPROFILE%\.codeassist\desktop-window.properties` | حجم النافذة وموضعها وحالة التكبير. |
| `%USERPROFILE%\.codeassist\prefs.properties` | الإعدادات: المظهر والمحرر والذكاء الاصطناعي وغيرها. |

يمكن تغيير الجذر بمتغيّر البيئة `CODESASSIST_HOME`.

### السجلات والتشخيص

كل ما يسجّله التطبيق يُكتب إلى `%USERPROFILE%\.codeassist\logs\codeassist.log`، وتُعرض السجلات نفسها في شاشة
**السجلات** داخل التطبيق. لإنتاج تقرير تشخيص كامل:

```powershell
& "$env:LOCALAPPDATA\CodeAssist\CodeAssist.exe" --diagnostics
```

يكتب التقرير في `%USERPROFILE%\.codeassist\logs\diagnostics-<timestamp>.txt` ويحدّث نسخة ثابتة الاسم بجانبه هي
`diagnostics-latest.txt`، ثم يفتح مجلد السجلات في المستكشف، لأن البرنامج الحزمي تطبيق رسومي لا يظهر له مخرَج في
الطرفية. ويضمّ التقرير الإصدار ونظام التشغيل وبيئة Java والمسارات والشاشات والذاكرة وآخر 400 سجل. وعند حدوث خطأ غير
متوقع يُكتب تقرير `crash-*` ويظهر تنبيه بمساره.

### العربية والاتجاه من اليمين إلى اليسار

الواجهة مترجمة بالكامل إلى العربية، ومعها خط IBM Plex Sans Arabic ليبقى النص العربي والإنجليزي متناسقين. تتبع
الواجهة لغة عرض Windows، ومع العربية ينقلب اتجاه الواجهة كلها إلى RTL: القوائم والأدراج والأيقونات وشريط المحرر
تتبع `LocalLayoutDirection`، مع بقاء الإنجليزية وبقية اللغات كما هي.

وإذا كانت نسخة Windows بالإنجليزية فيمكن تشغيل الواجهة العربية بالخيار `--lang ar` (أو `--lang ar-SA`)، إذ يُضبط
اللغة قبل رسم أول إطار فيتغيّر النص والاتجاه معًا. ولجعله دائمًا، أضف الخيار إلى هدف الاختصار:

```powershell
$shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut("$env:USERPROFILE\Desktop\CodeAssist (العربية).lnk")
$shortcut.TargetPath = "$env:LOCALAPPDATA\CodeAssist\CodeAssist.exe"
$shortcut.Arguments = "--lang ar"
$shortcut.Save()
```

### البناء من المصدر على Windows

يتطلب JDK 25، وAndroid SDK للتهيئة فقط، وInno Setup 6 لملف `.exe`:

```powershell
.\gradlew.bat :ide-desktop:test
.\gradlew.bat :ide-desktop:packageExe :ide-desktop:packageMsi :ide-desktop:createDistributable
```

لا يستطيع `jpackage` البناء المتقاطع، لذا تُبنى مثبّتات Windows على Windows فقط. سير العمل
`.github/workflows/desktop.yml` ينفّذ الخطوات نفسها على `windows-latest` (و`windows-11-arm` لمعمارية ARM64)، ويشغّل
اختبارات سطح المكتب، ويبني ملف APK ببيئة التشغيل المرفقة مع تعطيل كل مسارات Android SDK، ثم يرفق النتائج بالإصدار.
