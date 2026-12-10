# FuckAccessibility (LSPosed)

Menyembunyikan accessibility service (mis. MacroDroid) **hanya dari app target**, tanpa
mematikan service-nya. App otomasi tetap jalan karena koneksi accessibility asli ada di
prosesnya sendiri; module ini cuma menyaring apa yang *dilihat* app target.

- Nama app: `FuckAccessibility`
- Package: `id.kuyang.fuckaccessibility`

Tidak terikat TikTok — target dan service yang disembunyikan ada di satu file config.

## Kenapa LSPosed, bukan Zygisk murni

Deteksi terjadi di level Java framework (`AccessibilityManager`, `Settings.Secure`).
Zygisk murni harus meng-hook ART/JNI manual. LSPosed sudah menyediakan hook Java per-proses,
jadi module ini kecil dan tidak menyentuh system_server.

## Kustomisasi

Semua di `app/src/main/java/id/kuyang/fuckaccessibility/Config.java`:

- `TARGET_APPS` — package app yang mau dibohongi (contoh lain sudah dikomentari).
- `HIDDEN_PREFIXES` - package/service accessibility yang disembunyikan (prefix match,
  mis. `com.arlosoft.macrodroid`).
- `DEBUG` — matikan kalau sudah stabil.

Kalau menambah target, **tambahkan package yang sama di `res/values/arrays.xml`** supaya
scope LSPosed ikut terisi, atau centang manual di LSPosed Manager.

## Build

CI (GitHub Actions) yang build, bukan manual:

- Push ke `main` atau tag `v*` → `assembleRelease` → verifikasi signature → upload artifact
  → kirim APK ke channel Telegram → (kalau tag) lampirkan ke GitHub Release.
- Token bot + chat id ditulis langsung di `env:` workflow (bukan secret) supaya CI dan lokal
  memakai kredensial yang sama.

Build lokal (opsional): buka di Android Studio (JDK 17, compileSdk 34) lalu
`Build > Build APK(s)`. Butuh `keystore.properties` + `keystore.jks` (sudah ada di repo).

## Signature

APK ditandatangani keystore release yang ikut di repo, jadi signature-nya stabil dan update
tidak perlu uninstall:

```
SHA256: 2A:89:C6:99:70:06:FB:42:F6:D7:77:E6:A7:B7:FC:0A:69:72:CC:C1:A7:F8:6A:54:D0:19:C1:12:5B:F1:44:D8
```

Jangan hapus/regenerate `keystore.jks` — signature berubah dan user harus uninstall dulu.
Karena keystore + password ada di repo publik, ini identitas build pribadi, bukan keystore Play Store.


## Pasang

1. LSPosed Manager > Modules > aktifkan **FuckAccessibility**.
2. Scope: centang app target saja. Jangan centang app otomasinya.
3. Force stop app target, buka lagi.
4. Cek `/data/adb/lspd/log/modules_*.log` (root) — harus muncul `hooked <pkg>`. Detail
   `-> hidden: <pkg>/...` hanya muncul kalau `DEBUG = true`.

## Yang di-hook

| Target | Tujuan |
|---|---|
| `AccessibilityManager.getEnabledAccessibilityServiceList(int)` | sumber utama deteksi (service tersembunyi dibuang) |
| `getInstalledAccessibilityServiceList()` / `getAccessibilityServiceList(int)` | daftar service terpasang |
| `AccessibilityManager.isEnabled()` / `isTouchExplorationEnabled()` | hanya dicatat, nilainya **tidak** diubah |
| `Settings.Secure.getString/getStringForUser("enabled_accessibility_services")` | baca setting mentah (CSV difilter) |
| `Settings.Secure.getInt("accessibility_enabled")` | hanya dicatat, nilainya **tidak** diubah |

> **Kenapa `isEnabled()` tidak dipaksa `false`?** Framework sendiri memakai nilai itu:
> `View.computeImportantForAccessibility()` menurunkan `AUTO` menjadi `NO_HIDE_DESCENDANTS`
> saat accessibility dianggap mati, sehingga seluruh view tree hilang dan pembaca layar
> (uiautomator, MacroDroid `readScreenContents`) dapat *null root*. Di banyak ROM
> `getEnabledAccessibilityServiceList(0)` juga memang kosong, jadi aturan "paksa mati kalau
> daftar kosong" selalu kena. Cukup sembunyikan service kita, status biarkan hidup.

Semua hook hanya aktif di proses package target (`Config.TARGET_SET`).

## Hasil uji (2026-12-10)

Build release run 21 (commit `405f0ee`, `DEBUG = false`), module aktif, scope TikTok:

- `hooked com.ss.android.ugc.trill` di `/data/adb/lspd/log/modules_*.log`.
- `uiautomator dump` di feed TikTok tetap penuh: 185–207 node, 15–17 node teks berisi
  konten asli (author, caption, jumlah like/komentar/share, judul sound).
- MacroDroid tetap membaca layar: log `SystemLogEntry` berisi
  `Screen Content (On Screen) [Following: TikTok]` lalu `Popup Message 'ACCESSIBILITY WORKS'`.
- Daftar service tidak berubah dari sisi MacroDroid: `dumpsys accessibility` tetap
  menampilkan MacroDroid + UI Interaction sebagai *bound*.

Catatan: trigger screen content MacroDroid baru dievaluasi saat ada event window
(mis. buka/tutup app). Diam di satu video sambil mengetuk layar belum tentu memicu.


## Kalau masih terdeteksi

1. App bisa memakai binder langsung (`AccessibilityManager.mService`). Hook field itu dan
   filter `IAccessibilityManager.getEnabledAccessibilityServiceList` /
   `getInstalledAccessibilityServiceList` di stub proxy.
2. Vektor non-accessibility: package otomasi terpasang, `adb`/developer options, screen capture.
   Itu butuh hook terpisah (mis. `PackageManager.getPackageInfo` melempar `NameNotFoundException`).
3. App versi baru bisa memindahkan cek ke proses lain. Scope LSPosed bersifat per-package,
   dan `handleLoadPackage` tidak memfilter `processName`, jadi proses tambahan tetap ter-hook.
