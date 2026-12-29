# Nakışlık

Nakış makinesi desenlerini (VP3, PES, DST, JEF ve diğerleri) galeri gibi gösteren, düzenleyen ve üzerine saten yazı ekleyen Android uygulaması
(Android 8.0+, Türkçe ve İngilizce).

**English:** Nakışlık is an Android app (8.0+) that shows machine embroidery files (VP3, PES, PEC, DST, JEF, HUS, SHV, EXP, XXX, SEW, PCS, 10o) like a photo
gallery. It browses the phone, SD card and USB drives, extracts designs from ZIP/RAR/7z, plays the stitching order, adds satin lettering, saves VP3, and optionally
backs up to your own Google Drive. The interface is in English and Turkish; code comments are in Turkish. Licence: GPL-3.0.

<p><img src="magaza/tr/ekran-1.png" width="200" alt="Desen listesi"> <img src="magaza/tr/ekran-2.png" width="200" alt="Desen ayrıntısı"> <img src="magaza/tr/ekran-3.png" width="200" alt="Dikişi izleme"> <img src="magaza/tr/ekran-4.png" width="200" alt="Yazı ekleme"></p>

## Özellikler
- **Önizlenen formatlar:** VP3, SHV, HUS, PES, PEC, PCS, XXX, SEW, JEF, EXP, 10o, DST
- **Yalnızca listelenenler:** VP4, VIP, DHV (makine açabilir, uygulama çizemez)
- **Dil:** Türkçe ve İngilizce; telefonun dili ya da menüden seçilen dil
- Kasnak kontrolü: 120×120, 260×200, 360×200 ve isteğe bağlı 360×350 mm
- İplik görünümlü çizim, kumaş rengi seçimi, net yakınlaştırma
- Renk sırası, iplik adı/kodu ve renk başına dikiş sayısı
- Telefon, SD kart ve erişilebilen USB bellekteki bütün desenleri kendisi bulur ("Tüm dosyalara erişim" izni)
- Paylaşma: asıl desen dosyası ya da resim olarak
- Arama, sıralama, kasnağa göre filtre; kalıcı küçük resim önbelleği
- Çoklu seçim ve USB belleğe doğrulamalı kopyalama (var olan dosyanın üzerine yazmaz)
- Ad değiştirme: telefondaki ya da kategorideki desenin adı değişir, uzantısı aynı kalır; Drive'daki kopyanın adı da güncellenir
- Favori ve not: desenin içeriğine bağlıdır, dosya taşınsa ya da adı değişse de kalır; notlarda da arama yapılır
- Aynı desenleri bulma: içeriği birebir aynı dosyaları gösterir, fazla kopyaları siler (her desenden en az biri kalır)
- Dikiş sırasını oynatma ve tahminî dikim süresi (dakikada ortalama 650 dikiş, renk değişimi başına 1,5 dakika)
- Kategorilerde iç içe alt klasörler, yol satırıyla gezinme, taşıma; Drive yedeği aynı ağacı korur
- Telefon › Klasörler: telefonun gerçek klasör ağacında gezinme; geri dönünce liste kaldığı yerde durur. Takılan USB bellek ve SD kart ana klasörlerin başında kendiliğinden çıkar
- Yazı ve desen: kasnağa istenen sayıda saten yazı ve desen katmanı (yalnız yazı da olur), taşıma (kenar, orta ve eşit boşluk kılavuzlarıyla), döndürme, boyutlandırma, renk ve sıra; sonuç yeni bir VP3 olarak kaydedilir, asıl desenler değişmez. Desen boyutlandırılırken dikiş sayısı korunur, %80–120 dışında uyarılır
- Yazı fontları: uygulamayla gelen 24 font, telefonun Türkçe harfleri tam olan fontları ve eklenen TTF/OTF dosyaları
- Makineye gönder (WiFi): CREATIVATE Vault sitesini uygulama içinde açar, sayfa dosya isteyince seçili desenleri verir; girişi ve göndermeyi kullanıcı yapar (hizmetin koşulları otomatik erişimi yasaklar)
- Silme: seçilen desenler ya da klasördeki (alt klasörleriyle birlikte) desenler telefondan silinir; desen olmayan dosyalara dokunmaz
- Aç: tek bir desen ya da ZIP, RAR (RAR5 dahil), 7z arşivi; arşivdeki desenler klasöre veya kategoriye ayıklanır (şifreli arşivler açılmaz). WhatsApp'ta arşive dokununca da önerilir
- Kategoriler: desenlerin kopyaları uygulama içinde kategorilere ayrılır
- WhatsApp, e-posta ya da dosya yöneticisinde bir desene dokununca "Birlikte aç" listesinde çıkar
- Google Drive: kategorilerdeki desenler `Nakışlık/<kategori>` klasörlerine otomatik yüklenir (hemen; kalan olursa günde bir kez yeniden denenir)
  ve yeni telefonda geri yüklenir (Drive'daki desenleri silmez, üzerine yazmaz; silinenler, ayarlar, favoriler ve notlar `yedek.json`'da). Kurulum: [GOOGLE_DRIVE_KURULUMU.md](GOOGLE_DRIVE_KURULUMU.md)

DST, EXP ve 10o dosyalarında iplik rengi bulunmaz; bu dosyalarda temsilî renkler gösterilir.

## Derleme
```
gradlew.bat assembleDebug     (deneme)
gradlew.bat assembleRelease   (R8 ile küçültülmüş APK)
gradlew.bat bundleRelease     (Play paketi, AAB)
```
Sürüm imzası ve AdMob kimlikleri git'e girmeyen `yayin.properties` dosyasından okunur; örneği `yayin.ornek.properties`. Kimlikler boşsa APK'da Google'ın
deneme reklamı çıkar, Play paketinde reklam kapalıdır. Mağaza metinleri ve beyanlar: [magaza/PLAY_CONSOLE.md](magaza/PLAY_CONSOLE.md).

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
- `Notes.kt` — favori ve notlar; `Duplicates.kt` — aynı desenler; `Playback.kt` — dikiş sırası ve süre tahmini
- `VaultActivity.kt` — CREATIVATE Vault sayfası
- `Text.kt` — iki dilli metinler (`res/values`, `res/values-tr`); `Ads.kt` — reklam şeridi ve rıza; `App.kt` — ekran boşlukları
- `MainActivity.kt` — Telefon, Kategoriler ve Yedek sekmeleri; `DetailActivity.kt` — büyük önizleme

Format bilgisi ve paletler [pyembroidery](https://github.com/EmbroidePy/pyembroidery) (MIT) projesinden uyarlanmıştır.
Yazıları satene [ZigZag](https://github.com/simpsoka/zigzag) 0.1.28'in motoru çevirir (Apache 2.0, npm paketi `zigzag-embroidery`,
`app/src/main/assets/zigzag`). Motor görünmeyen bir WebView'de internetsiz çalışır (`Letters.kt`), Chrome 96 ya da üstünü ister.
ZigZag'in StitchLetter modeli ayrı lisanslıdır ve uygulamada **yoktur**. VP3 yazıcısı (`Vp3Writer.kt`) pyembroidery (MIT) ve
ZigZag'in dosya düzenini izler. Fontların lisansları (OFL 1.1, Yellowtail Apache 2.0) `app/src/main/assets/fonts` içindedir;
hepsi uygulamada menüden "Lisanslar" ile okunur.

Arşivler [libarchive-android](https://github.com/zhanghai/libarchive-android) (Apache 2.0) ile okunur.

## Lisans
[GNU GPL 3.0](LICENSE) ve Google kitaplıkları için [ek izin](LISANS_EKI.md). Gizlilik politikası: [Türkçe](https://rdncgr.github.io/nakislik/gizlilik.html),
[English](https://rdncgr.github.io/nakislik/privacy.html). Nakışlık bağımsız bir uygulamadır; PFAFF, CREATIVATE ve diğer adlar sahiplerinin markalarıdır.
