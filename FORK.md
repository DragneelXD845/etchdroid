# Aturan Fork

Fork dari [EtchDroid](https://github.com/EtchDroid/EtchDroid) oleh Davide Depau, dimodifikasi oleh DragneelXD845.
Lisensi tetap **GPL v3**.

Prinsip utama: **tambah file baru, sesedikit mungkin mengubah file asli.**

## 1. Lisensi dan identitas

- [ ] `LICENSE` dan pemberitahuan hak cipta asli tidak dihapus.
- [ ] README menyebut bahwa ini fork yang dimodifikasi, beserta tanggalnya.
- [ ] Source code setiap rilis tersedia, dengan tag yang sama dengan APK-nya.
- [ ] Nama, ikon, dan banner berbeda dari aslinya, dan tidak terkesan resmi.
- [ ] Library atau kode tambahan cocok dengan GPL v3.

## 2. Aturan kode

| Hal | Aturan |
| --- | --- |
| Nama paket | Ubah `applicationId` saja. `namespace` dan folder `eu/depau/etchdroid` tetap. |
| Nama dan ikon | Timpa lewat `app/src/foss/res/`, jangan ubah `app/src/main/res/`. |
| Teks "EtchDroid" | Timpa per bahasa yang didukung (`values`, `values-id`) atau pakai skrip pengganti. Jangan edit semua terjemahan dengan tangan. |
| Tema | Warna baru di `ui/theme/BrandColor.kt`. Di `Theme.kt` ubah hanya rujukan warnanya. |
| Fitur baru | Taruh di `eu/depau/etchdroid/extra/`. Di file asli cukup satu baris pemanggil, beri komentar `// tambahan fork`. |
| Format | Jangan auto-format atau "optimize imports" pada file asli. |
| Commit | Satu commit untuk satu perubahan. |

## 3. Varian build

Rilis memakai varian `foss` (tanpa Sentry, Firebase, dan Google Play).
`ETCHDROID_ENABLE_SENTRY` tidak boleh diisi.

```bash
./gradlew assembleFossDebug
./gradlew testFossDebugUnitTest
```

## 4. Sinkron dengan repo asli

Lakukan minimal setiap ada rilis baru.

Branch `main` adalah cermin repo asli: jangan commit atau merge PR ke sana.
Semua perubahan fork ada di `drFlash` (branch default).

```bash
# sekali saja
git remote add upstream https://github.com/EtchDroid/EtchDroid.git
git config rerere.enabled true

# perbarui main (atau tombol Sync fork di GitHub)
git fetch upstream
git switch main && git merge --ff-only upstream/main && git push origin main

# bawa update ke drFlash
git switch drFlash && git pull
git switch -c sync-upstream
git merge main
git push -u origin sync-upstream   # lalu buat PR ke drFlash
```

Jangan pakai tombol **Discard commits** di GitHub, karena perubahan fork akan hilang.

### Cek setelah sinkron

- [ ] Build dan unit test `foss` berhasil.
- [ ] Aplikasi sudah dicoba di HP.
- [ ] Tidak ada telemetri, tautan donasi asli, atau nama "EtchDroid" yang muncul lagi di dalam aplikasi.
- [ ] `versionCode` rilis lebih tinggi dari rilis fork sebelumnya.

## 5. Keamanan rilis

- [ ] Keystore dan kata sandi tidak pernah masuk repo (simpan di GitHub Secrets).
- [ ] Keystore punya cadangan di tempat aman.

## 6. Daftar file asli yang diubah

Perbarui setiap kali mengubah file milik repo asli.

Daftar file asli yang diubah bisa dicek dengan (clone harus lengkap, bukan `--depth`):

```bash
git fetch upstream
git diff --name-only --diff-filter=MDR upstream/main...HEAD
```

| File | Alasan |
| --- | --- |
| `.github/workflows/build-test-debug.yml` | Pemicu diarahkan ke branch `drFlash`. |
| `README.md` | README khusus drFlash. |
| `app/build.gradle.kts` | Identitas drFlash di blok `foss`, dan tanda tangan dari environment (blok di akhir file). |
| `app/src/main/AndroidManifest.xml` | Pintu masuk (ikon, buka file ISO/IMG) pindah ke `extra/DrFlashActivity`, dengan tema jendela hitam `DrFlashTheme`. |
| `app/src/main/java/eu/depau/etchdroid/service/WorkerService.kt` | Satu baris impor, supaya notifikasi membuka layar satu halaman. |

## 7. UI satu layar

Seluruh tampilan drFlash ada di `eu/depau/etchdroid/extra/` (warna di `ui/theme/BrandColor.kt`).
Dari repo asli dipakai intinya: `WorkerService`, penyimpanan USB, intent, `ProgressActivityViewModel`,
dan `AutoJobRestarter`. Layar asli (`MainActivity`, `ProgressActivity`, dan lainnya) dibiarkan utuh
tetapi tidak dipakai, supaya sinkron tidak bentrok.

Karena layar asli tidak dipakai, **perubahan tampilan dari repo asli tidak otomatis muncul**.
Setelah sinkron, periksa:

- [ ] Perubahan di `ui/MainActivity.kt`, `ui/ConfirmOperationActivity.kt`, `ui/ProgressActivity.kt`
      (pemeriksaan atau perbaikan alur baru perlu disalin ke `extra/`).
- [ ] Impor `DrFlashActivity as ProgressActivity` di `WorkerService.kt` masih ada.
- [ ] Daftar di halaman `man` masih sama dengan daftar perangkat dan image asli.

Font JetBrains Mono (SIL OFL 1.1, cocok dengan GPL v3) ada di `app/src/main/res/font/`, lisensinya di
`app/src/main/assets/licenses/`.

Layar ini tidak meminta persetujuan telemetri, jadi hanya varian `foss` yang dirilis.
