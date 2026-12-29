# Play Console: ne yazılacak

Sıra Play Console'daki sırayla aynıdır. **[SİZ]** yazan yerleri yalnızca hesap sahibi yapabilir.

## 1. Başlamadan önce [SİZ]
1. **Geliştirici hesabı** (bir kez 25 USD) ve kimlik doğrulaması.
2. **AdMob hesabı:** Uygulama ekleyin (Android, "henüz mağazada değil"), bir **Banner** reklam birimi oluşturun. İki kimliği `yayin.properties` dosyasına yazın:
   `admobUygulama=ca-app-pub-…~…` ve `admobSerit=ca-app-pub-…/…`. Boş kalırsa Play paketi **reklamsız** çıkar.
3. AdMob → **Gizlilik ve mesajlaşma**: Avrupa (GDPR) mesajını oluşturup yayımlayın. Yayımlanmazsa rıza penceresi çıkmaz ve Avrupa'da reklam gösterilmez.
4. `app/yukleme.keystore` ve `yayin.properties` dosyalarını **yedekleyin**.
5. **Google Drive girişi:** [GOOGLE_DRIVE_KURULUMU.md](../GOOGLE_DRIVE_KURULUMU.md) içindeki "Yeni paket adı" bölümü. Yapılmazsa Drive yedeği çalışmaz.

## 2. Uygulama oluştur
| Alan | Değer |
|---|---|
| Ad | Nakışlık: Nakış Görüntüleyici |
| Varsayılan dil | Türkçe (tr-TR); İngilizce (en-US) çeviri olarak eklenir |
| Tür / ücret | Uygulama / Ücretsiz (ücretsizden ücretliye sonradan geçilemez) |
| Paket adı | `com.rdncgr.nakislik` |

## 3. Mağaza girişi
| Alan | Türkçe | İngilizce |
|---|---|---|
| Ad (30) | [baslik.txt](tr/baslik.txt) | [title.txt](en/title.txt) |
| Kısa açıklama (80) | [kisa.txt](tr/kisa.txt) | [short.txt](en/short.txt) |
| Tam açıklama (4000) | [uzun.txt](tr/uzun.txt) | [full.txt](en/full.txt) |
| Yenilikler | [yenilikler.txt](tr/yenilikler.txt) | [whatsnew.txt](en/whatsnew.txt) |
| Simge 512 × 512 | [simge.png](simge.png) | aynı |
| Öne çıkan görsel 1024 × 500 | [tr/one-cikan.png](tr/one-cikan.png) | [en/one-cikan.png](en/one-cikan.png) |
| Telefon ekran görüntüleri | `tr/ekran-1…5.png` | `en/ekran-1…5.png` |

Kategori: **Araçlar** (Tools). İletişim e-postası: rdncgr@rdncgr.com. Web sitesi: https://rdncgr.github.io/nakislik/

## 4. Uygulama içeriği (beyanlar)
| Beyan | Yanıt |
|---|---|
| Gizlilik politikası | https://rdncgr.github.io/nakislik/gizlilik.html |
| Reklamlar | AdMob kimlikleri girildiyse **Evet, reklam içeriyor**. Kimliksiz paket yüklenirse Hayır |
| Uygulama erişimi | **Bütün işlevler özel erişim olmadan kullanılabilir.** Not (İngilizce): *Google Drive backup and the CREATIVATE Vault page are optional and use the user's own third-party accounts. All core features work without signing in.* |
| İçerik derecelendirmesi | Kategori: Yardımcı program / üretkenlik. Şiddet, cinsellik, küfür, uyuşturucu, kumar: Hayır. Kullanıcılar arası etkileşim, konum paylaşımı, dijital satın alma: Hayır |
| Hedef kitle | **18 yaş ve üzeri.** Çocuklara hitap ediyor mu: Hayır (çocuk seçilirse Aileler politikası ve ek reklam kuralları gelir) |
| Haber uygulaması / Devlet uygulaması | Hayır / Hayır |
| Finansal özellikler / Sağlık | Yok / Yok |
| Reklam kimliği (AD_ID) | **Evet**; amaç: *Reklamcılık veya pazarlama* (Google Mobile Ads SDK kullanır) |

### Tüm dosyalara erişim izni (en riskli adım)
- **Temel işlev:** *File management* (dosya yönetimi). **Medya dosyası erişimi gerekçesini seçmeyin:** Google onu bu izin için kabul etmez.
- **Metin (İngilizce, forma yapıştırın):**
  > Nakışlık is a file manager for machine embroidery files (VP3, PES, DST, JEF, HUS, EXP and others). Its core purpose is to find, browse, preview, rename, delete, de-duplicate, copy and extract these files across all folders of shared storage, SD cards and USB drives, so that users can prepare a USB drive for their embroidery machine.
  >
  > MediaStore cannot be used: embroidery formats are not images, video, audio or documents, so MediaStore does not index them for other apps and they have no registered MIME types. The Storage Access Framework cannot be used for the core feature: it requires the user to pick each folder tree, does not allow the root of internal storage or the Downloads folder to be granted, and cannot find designs that users receive in different apps' folders. It is offered as a fallback for opening single files when the permission is not granted.
  >
  > All processing happens on the device. The app opens only embroidery files, and files are changed or deleted only after the user selects and confirms.
- **Video (zorunlu, 30-60 sn) [SİZ]:** İzin ekranı → bütün desenlerin listelenmesi → klasörlerde gezme → yeniden adlandırma → silme → USB'ye kopyalama. YouTube'a "liste dışı" yüklenir.
- **Reddedilirse:** İtirazda dosya yönetimi işlevlerini vurgulayın. Yine olmazsa izin kaldırılıp klasörlerin tek tek seçildiği bir sürüm gerekir.

### Veri güvenliği formu
Genel: veri toplanıyor/paylaşılıyor **Evet**; aktarımda şifreleniyor **Evet**; hesap oluşturma **Yok**; silme isteği yolu: gizlilik sayfasındaki "Verilerinizi silme".

| Veri türü | Toplanıyor | Paylaşılıyor | İsteğe bağlı | Amaç | Kaynak |
|---|---|---|---|---|---|
| Yaklaşık konum (IP'den) | Evet | Evet | Hayır | Reklam, analiz, sahtekârlığı önleme | AdMob |
| Uygulama etkileşimleri | Evet | Evet | Hayır | Reklam, analiz, sahtekârlığı önleme | AdMob |
| Kilitlenme günlükleri, tanılama | Evet | Evet | Hayır | Reklam, analiz, sahtekârlığı önleme | AdMob |
| Cihaz veya diğer kimlikler | Evet | Evet | Hayır | Reklam, analiz, sahtekârlığı önleme | AdMob |
| Dosyalar ve belgeler | Evet | Hayır | **Evet** | Uygulama işlevi (kullanıcının kendi Drive'ına yedek) | Drive |

Reklamsız paket yüklenirse ilk dört satırı işaretlemeyin. Göndermeden önce Google'ın güncel AdMob veri açıklamasıyla karşılaştırın:
https://developers.google.com/admob/android/next-gen/privacy/play-data-disclosure

## 5. Yükleme ve test
1. `gradlew.bat bundleRelease` → `app/build/outputs/bundle/release/app-release.aab`. Play App Signing açık kalsın.
2. Yüklemeden sonra **Test ve yayınla → Uygulama bütünlüğü → Play uygulama imzalama** sayfasındaki SHA-1'i Google Cloud'a ikinci Android istemcisi olarak ekleyin.
   Eklenmezse Play'den kuranlarda Drive çalışmaz.
3. 13 Kasım 2023'ten sonra açılmış **kişisel** hesaplarda: kapalı testte en az **12 test kullanıcısı 14 gün kesintisiz** kayıtlı kalmalı, sonra "Üretim erişimi" istenir.
4. Yayından sonra AdMob'da uygulamayı mağaza girişine bağlayın ve geliştirici web sitesinin **köküne** `app-ads.txt` koyun (metnini AdMob verir).
   Play'deki web sitesi alanı bu dosyanın bulunduğu alan adı olmalıdır; `github.io` altındaki alt klasör yetmez, bu iş için rdncgr.tr kullanılabilir.
