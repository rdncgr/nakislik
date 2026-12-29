# Google Drive kurulumu (bir kez yapılır)

> **Durum (23 Aralık 2026): tamamlandı.** Proje `vp3-goruntuleyici`, yayın durumu "In production". Aşağıdaki adımlar yalnızca
> kurulumu yinelemek gerekirse lazım olur.

Google, Drive'a yükleme yapan her uygulamanın bir Google Cloud projesinde tanıtılmasını ister. Ücretsizdir, kart bilgisi gerekmez.
Google ekranların yerini zaman zaman değiştirir; bir menüyü bulamazsanız üstteki arama kutusuna adını yazın.

1. **Proje:** https://console.cloud.google.com/projectcreate adresinde `Nakislik` adıyla bir proje oluşturun ve
   sayfanın üstünde bu projenin seçili olduğunu denetleyin.
2. **Drive API:** https://console.cloud.google.com/apis/library/drive.googleapis.com sayfasında **Etkinleştir** (Enable) deyin.
3. **İzin ekranı:** https://console.cloud.google.com/auth/overview sayfasında **Başlayın** (Get started) deyin. Uygulama adı
   `Nakislik`, destek e-postası kendi adresiniz, kitle (Audience) **Harici** (External).
4. **Sayfalar:** `web/vp3/` klasöründeki iki sayfa `rdncgr.tr/vp3/` adresinde yayında olmalı. **Branding** sayfasına ana sayfa
   `https://rdncgr.tr/vp3/`, gizlilik `https://rdncgr.tr/vp3/gizlilik.html`, yetkili alan adı `rdncgr.tr` yazılır. Bunlar olmadan
   yayınlama düğmesi açılmaz.
5. **Yayınlama:** **Kitle** (Audience) sayfasında **Uygulamayı yayınla** (Publish app) deyin. "Test" durumunda kalırsa yalnızca
   eklediğiniz test kullanıcıları bağlanabilir ve izin 7 günde bir düşer.
6. **Kimlik:** https://console.cloud.google.com/auth/clients sayfasında **İstemci oluştur** (Create client), tür **Android**:
   - Paket adı: `com.rdncgr.nakislik`
   - SHA-1: `CC:57:24:CE:4A:67:D6:B8:9B:DB:06:D2:64:30:D6:F6:45:7F:16:6F`

Uygulamaya hiçbir şifre ya da anahtar girilmez; Google uygulamayı paket adı ve SHA-1 ile tanır.
Ayarların etkinleşmesi birkaç dakika sürebilir. Sonra uygulamada **Yedek → Google Drive'a bağlan** deyin.

## Hata mesajları
- **"Google Cloud kurulumu eksik ya da hatalı"**: 6. adımdaki paket adını ve SHA-1'i denetleyin.
- **"Google Drive API etkin değil"**: 2. adımı doğru projede yapın.

## İmza anahtarı
SHA-1, `app/imza.keystore` dosyasına aittir. Dosya Git'e eklenmez; **yedeğini alın**. Kaybolursa yeni sürüm eskisinin üzerine
kurulamaz ve 6. adım yeni SHA-1 ile yinelenir.

## Yeni paket adı (5.0 ve sonrası)
Uygulamanın adı ve paketi değişti. Aynı Google Cloud projesinde **Clients → Create client → Android** ile şu istemcileri ekleyin; paket adı hepsinde `com.rdncgr.nakislik`:

| Ne için | SHA-1 |
|---|---|
| Elden kurulan APK (yükleme anahtarı) | `33:BC:65:9A:95:99:50:86:95:C3:87:53:D3:3D:18:68:59:66:3D:A7` |
| Bilgisayarda deneme derlemesi | `CC:57:24:CE:4A:67:D6:B8:9B:DB:06:D2:64:30:D6:F6:45:7F:16:6F` |
| Play'den kurulan sürüm | Play Console → Uygulama bütünlüğü → Play uygulama imzalama sayfasındaki SHA-1 |

**Branding** sayfasında uygulama adını "Nakışlık", gizlilik bağlantısını yeni sayfayla değiştirin. **Yeni proje açmayın:** `drive.file` izni projeye bağlıdır;
başka projede eski yedek görünmez.
