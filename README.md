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
| `AccessibilityManager.getEnabledAccessibilityServiceList(int)` | sumber utama deteksi; untuk kode app hasilnya **kosong**, untuk framework disaring |
| `getInstalledAccessibilityServiceList()` / `getAccessibilityServiceList(int)` | daftar service terpasang; sama, kosong untuk kode app |
| `AccessibilityManager.isEnabled()` / `isTouchExplorationEnabled()` | **`false`** untuk kode app |
| `Settings.Secure.getString/getStringForUser("enabled_accessibility_services")` | baca setting mentah; `""` untuk kode app, CSV disaring untuk framework |
| `Settings.Secure.getInt("accessibility_enabled")` | **`0`** untuk kode app |
| `ContentResolver.query("content://settings/secure")` | jalur pintas yang melewati `Settings`; nilai a11y dikosongkan untuk kode app |

> **Kenapa pemanggil dibedakan (`appCaller()`)?** Kode app (detektor) harus melihat
> accessibility **mati**, sementara framework harus tetap melihatnya **hidup**:
> `View.notifyViewAccessibilityStateChangedIfNeeded()` berhenti total kalau
> `AccessibilityManager.isEnabled() == false` dan `sendAccessibilityEvent()` melempar
> `IllegalStateException`, sehingga tidak ada event yang sampai ke MacroDroid.
> `View.computeImportantForAccessibility()` juga menurunkan `AUTO` menjadi
> `NO_HIDE_DESCENDANTS` saat a11y mati, jadi seluruh view tree bisa hilang dan pembaca layar
> (uiautomator, MacroDroid `readScreenContents`) dapat *null root*.
> Jadi `isEnabled()` mengembalikan `false` hanya bila frame pemanggil pertama berasal dari app
> (bukan `android.*`/`com.android.internal.*`/`java.*`), dan nilai asli dipakai untuk framework.
> Efeknya: detektor melihat mati, event + view tree tetap hidup.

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

### Uji ulang build final v1.0.33 (spoof caller-aware, log mati)

Build rilis run 33 (commit `07460f9`, `DEBUG = false`, sertifikat rilis terverifikasi)
dipasang di atas v1.0.32 lalu diuji pada proses TikTok baru (`14829`):

- `isEnabled` untuk kode app tetap `false`, sementara framework melihat nilai asli
  `true` di 32/32 panggilan (sebelumnya `mIsEnabled` keracunan jadi `false`).
- `uiautomator dump` di feed tetap penuh: 182 node, 14 node teks asli.
- Macro `ACCESSIBILITY WORKS` tetap jalan (`Popup Message` di `SystemLogEntry`
  12 detik setelah pindah app + scroll).
- `settings get secure accessibility_enabled` = `1`, CSV service utuh, dan
  `dumpsys accessibility` masih menampilkan MacroDroid + UI Interaction sebagai *bound*.
- Log runtime hanya menyisakan `hooked com.ss.android.ugc.trill` plus pesan gagal hook.



## Kalau masih terdeteksi

1. App bisa memakai binder langsung (`AccessibilityManager.mService`). Hook field itu dan
   filter `IAccessibilityManager.getEnabledAccessibilityServiceList` /
   `getInstalledAccessibilityServiceList` di stub proxy.
2. Vektor non-accessibility: package otomasi terpasang, `adb`/developer options, screen capture.
   Itu butuh hook terpisah (mis. `PackageManager.getPackageInfo` melempar `NameNotFoundException`).
3. App versi baru bisa memindahkan cek ke proses lain. Scope LSPosed bersifat per-package,
   dan `handleLoadPackage` tidak memfilter `processName`, jadi proses tambahan tetap ter-hook.
