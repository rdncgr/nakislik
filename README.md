# VP3 Görüntüleyici (Android)

PFAFF creative expression 750'nin açtığı nakış dosyalarını galeri gibi gösteren Android uygulaması (Android 8.0+).

## Özellikler
- **Önizlenen formatlar:** VP3, SHV, HUS, PES, PEC, PCS, XXX, SEW, JEF, EXP, 10o, DST
- **Yalnızca listelenenler:** VP4, VIP, DHV (makine açabilir, uygulama çizemez)
- Kasnak kontrolü: 120×120, 260×200, 360×200 ve isteğe bağlı 360×350 mm
- İplik görünümlü çizim, kumaş rengi seçimi, net yakınlaştırma
- Renk sırası, iplik adı/kodu ve renk başına dikiş sayısı
- Telefon, SD kart ve erişilebilen USB bellekteki bütün desenleri kendisi bulur ("Tüm dosyalara erişim" izni)
- Paylaşma: asıl desen dosyası ya da resim olarak
- Arama, sıralama, kasnağa göre filtre; kalıcı küçük resim önbelleği
- Çoklu seçim ve USB belleğe doğrulamalı kopyalama (var olan dosyanın üzerine yazmaz)
- Ad değiştirme: telefondaki ya da kategorideki desenin adı değişir, uzantısı aynı kalır; Drive'daki kopyanın adı da güncellenir
- Silme: seçilen desenler ya da klasördeki desenler telefondan silinir (desen olmayan dosyalara dokunmaz)
- Aç: tek bir desen ya da ZIP, RAR (RAR5 dahil), 7z arşivi; arşivdeki desenler klasöre veya kategoriye ayıklanır (şifreli arşivler açılmaz)
- Kategoriler: desenlerin kopyaları uygulama içinde kategorilere ayrılır
- WhatsApp, e-posta ya da dosya yöneticisinde bir desene dokununca "Birlikte aç" listesinde çıkar
- Google Drive: kategorilerdeki desenler `VP3 Görüntüleyici/<kategori>` klasörlerine otomatik yüklenir (hemen; kalan olursa günde bir kez yeniden denenir)
  ve yeni telefonda geri yüklenir (Drive'daki desenleri silmez, üzerine yazmaz; silinenler ve ayarlar `yedek.json`'da). Kurulum: [GOOGLE_DRIVE_KURULUMU.md](GOOGLE_DRIVE_KURULUMU.md)

DST, EXP ve 10o dosyalarında iplik rengi bulunmaz; bu dosyalarda temsilî renkler gösterilir.

## Derleme
```
gradlew.bat assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`

"Unable to delete directory" hatası çıkarsa: `attrib -R "app\build\*" /S /D`

## Test
```
gradlew.bat compileDebugUnitTestKotlin processDebugUnitTestJavaRes
bash tools/run_tests.sh
```
Beklenen sonuçlar `py -X utf8 tools/make_fixtures.py` ile pyembroidery'den üretilir.

## Kod
- `Formats.kt` — format okuyucuları; `Design.kt` — desen modeli ve kasnaklar; `Palettes.kt` — iplik paletleri
- `Renderer.kt` — dikiş çizimi; `DesignView.kt` — yakınlaştırılabilir önizleme
- `Library.kt` — okuma, önbellek, tercihler; `CopyHelper.kt` — USB'ye kopyalama
- `CategoryStore.kt`, `CategoryDialogs.kt` — kategoriler; `DriveSync.kt` — Drive REST ve yükleme; `Drive.kt` — Google izni, arka plan işi
- `Device.kt` — cihaz taraması ve depolama izni; `ShareHelper.kt` — paylaşma
- `FileOps.kt` — dosya kaydetme ve silme; `Extract.kt` — "Aç" ve arşivden ayıklama
- `MainActivity.kt` — Telefon, Kategoriler ve Yedek sekmeleri; `DetailActivity.kt` — büyük önizleme

Format bilgisi ve paletler [pyembroidery](https://github.com/EmbroidePy/pyembroidery) (MIT) projesinden uyarlanmıştır.
Arşivler [libarchive-android](https://github.com/zhanghai/libarchive-android) (Apache 2.0) ile okunur.
