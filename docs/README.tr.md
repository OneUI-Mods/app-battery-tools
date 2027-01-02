# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | **Türkçe** | [Español](README.es.md)

Kurulum için Android 15 (API 35) veya üzerini çalıştıran bir `arm64-v8a` cihazı gerekir.

Seçili uygulamalarda gereksiz pil ve bellek tüketimini azaltan bir Vector / Xposed modülüdür. App Battery Tools `v0.9.28`, Android 15–17 (targetSdk 37), libxposed API 102 ve tam 10 dilde yerelleştirme desteği sunar.

Kararlı sürümü [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest) üzerinden kurabilir veya güncelleyebilirsiniz.

## Cihaz açıldıktan sonra otomatik başlatma

Cihaz açıldıktan sonra otomatik başlatma ayar ekranından açılıp kapatılabilir. Kayıtlı bir tercih yoksa varsayılan olarak açıktır; önceden kaydedilmiş kapalı tercihi korunur. Otomatik başlatma yalnızca yapılandırılmış özellikleri geri yükler; genel anahtarı, izinleri veya kilit durumu kısıtlamalarını değiştirmez. Anahtar **Hakkında** sekmesinde bulunur. Kapalı olsa bile desteklenen bir uygulama açıldığında isteğe bağlı ayar yükleme kullanılabilir olmaya devam eder. Ayar verilerinin hazırlanması ilk kilit açmayı bekler ve yerleşik hizmet ya da periyodik yoklama eklemez.

## Başlatma sonrası ilk kilit açma

Ayarlara veya önbelleğe alınmış analiz sonuçlarına ihtiyaç duyan hook başlatma işlemi, cihaz açıldıktan sonraki ilk kullanıcı kilit açmasını bekler. Sonraki normal ekran kilitlenmeleri başlatmayı tekrarlamaz. Mevcut ekran kapalı güç tasarrufu ve güvenlik davranışları korunur. Kilit açma bildirimi olay tabanlı çalışır; yoklama veya yeni yerleşik hizmet eklenmez.

## Desteklenen özellikler (43 uygulama ve bileşen)

| Uygulama veya bileşen | Bağımsız olarak değiştirilebilen davranış |
| --- | --- |
| Samsung ekran ayarı | Kamera kullanımı sonrası özel bekleme iş parçacığının çöp toplayıcıya (GC) bağlı kalmadan boşa geçmesini sağlar |
| Windows ile Bağlantı | İşaretçi (beacon) veritabanını paylaşır, başarısız aktarım sonrası kalan istemcileri serbest bırakır, bağlantı kesildikten sonra açık kalan Nano iş parçacıklarını ve UDP soketlerini temizler, kullanılmayan adayları temizler, tanılama görevlerini engeller, İki Telefon modu durumunu ve Samsung MDX özellik kontrollerini önbelleğe alır ve tam harici depolama taramalarını sınırlar |
| Keikyu App (京急アプリ) | Pazarlama SDK'sının izin değişikliklerini kontrol etmek ve alarmları yeniden zamanlamak için kullandığı iki periyodik alarmı durdurur |
| Home Assistant | Arka plan konum güncellemelerini 5 dakikada bir (en az 1 dakika arayla) ve en az 50 m hareketle ister. Toplu teslimat güncellemeleri en fazla 15 dakika geciktirebilir. Bölge olayları, yüksek doğruluk modu ve tek seferlik istekler kendi ayarlarını korur |
| Govee Home | Wi-Fi bağlantısı yokken BLE keşfini durdurur ve yeniden bağlanınca sürdürür |
| Sesame (セサミ) | Uygulama görünmediğinde veya ekran kapalıyken ve ayrıca Wi-Fi bağlantısı yokken BLE taramasını duraklatır. Sürekli engelleme uygulama görünürken de geçerlidir (varsayılan olarak kapalıdır). Tüm pencereler gizlendikten 1,5 saniye sonra GPU ve glif önbelleklerini temizler. Web tabanlı cihaz ayarları ekranlarındaki 500 ve 400 piksellik boşlukları 16 piksele indirir (varsayılan olarak açıktır) |
| Earpiece EQ | Aynı çıkış cihazı kimlikleri ve doğrulama düzenli ifadeleri için yapılan hesaplamaları yeniden kullanır |
| ECOVACS HOME | Matter denetleyicisi durduktan sonra özel çoklu yayın (multicast) kilidini serbest bırakır ve yeniden kullanıldığında tekrar alır |
| Weathernews | WxBeacon2 kapatıldığında veya aralığı değiştirildiğinde eski periyodik zamanlayıcıları durdurur |
| SmartThings | mDNS keşfinin başlatılması temizleme aşaması devralmadan kesildiğinde özel kilidi geri verir |
| Tapo | Matter keşfi başlatma çağrısı eşzamanlı olarak başarısız olduğunda o çağrının aldığı kilit referansını geri verir |
| Simeji | Tanılama SDK'sının 500 ms'lik ANR izleme kaydını devre dışı bırakır ve klavye gizlendikten sonra GPU, glif, ekran dışı arabellek, kullanılmayan görüntü önbelleklerini ve boş yerel yığını (native heap) serbest bırakır (Insets tabanlı IME geçişleri dahil) |
| Multiple Picture Wallpaper | Tüm duvar kağıdı motorları 4 saniye gizli kaldıktan sonra GPU önbelleklerini ve boş yerel yığını serbest bırakır; görünürken 5 saniye hareketsiz kalındığında aktif duvar kağıdı dokularını bozmadan temizlenebilir GPU geçici belleğini ve boş yerel yığını geri kazanır |
| Dynamic Island (mtisland) | Uygulama simgelerini yalnızca çizilirken yükler, görüntü bellek önbelleğini 16 MB ile sınırlar ve boşta kalan GPU geçici arabelleklerini serbest bırakır |
| Galaxy Store | Mağaza gizlendiğinde ana sayfa banner videosunu durdurur ve kod çözücülerini serbest bırakır; tekrar açıldığında mağazanın normal oynatma yoluyla devam eder |
| LANDrop | Sahip olan Flutter motorunun durduğu doğrulandıktan sonra keşif kilidini serbest bırakır |
| Continuity Service | Bazı BLE durdurma istekleri istisna fırlatsa bile kalan BLE durdurma isteklerini sürdürür |
| Digi Police | Bölge bildirimleri kapalıyken gereksiz konum hizmeti başlatmalarını engeller ve kapanışta hizmetin kaydettiği alıcıları serbest bırakır |
| LINE | Günlük yüklemelerini, kullanım raporlarını ve ücretsiz deneme ile önerilerin periyodik senkronizasyonunu engeller. Arama/mesaj alarmları, sohbet yedekleri, arama dizinleme ve şifreleme anahtarı doğrulamaları etkilenmez |
| Otora Monitor | Medya oturumu listesini ekran kapalıyken en fazla 60 saniye, boştayken 15 saniye, oynatma sırasında 2 saniye yeniden kullanır; oturum değişiklikleri önbelleği anında geçersiz kılar |
| MicroG (Morphe) | Ekran açıkken bağlantı denetimlerini (heartbeat) en az 15 dakika, yeniden denemeleri en az 5 dakika sonrasına zamanlar. Ekran kapalıyken bu alt sınırları sırasıyla 30 ve 15 dakikaya çıkarır ve cihaz uyanmalarını bastırır. Yeniden bağlanma ve bildirimler gecikebilir |
| Güvenli Klasör (MicroG) / SystemUI | Güvenli Klasör’ün tüm pencereleri gizlendikten 4 saniye veya ekran kapandıktan 2,5 saniye sonra yalnızca klasördeki MicroG (Morphe) zorla durdurulur. Bölünmüş ekranda veya açılır pencerede görünürken durdurulmaz. Ana profildeki (kullanıcı 0) MicroG etkilenmez. Uyumlu bir uygulama yeniden açılana kadar bildirim gelmeyebilir. |
| DevCheck / SystemUI | 0 numaralı kullanıcının DevCheck uygulaması gizlenip önbelleğe alındığında SystemUI, ekran açıksa 15 saniye, kapalıysa 3 saniye sonra uygulamayı zorla durdurur. Shizuku yardımcı işlemi de sonlanır. Kayan izleme penceresi veya bir hizmet etkinken uygulama çalışmaya devam eder. |
| Threads ve Instagram | Tanılama yüklemelerini en az 6 saat erteler ve raporlama işlerini engeller. Instagram'da ayrıca Reels ön yüklemesini ve seçili periyodik anlık bildirim kontrollerini engeller; aynı arka plan veri çekme işinin yeniden zamanlanmasını 2 saatte bir ile sınırlar |
| Samsung Health | Seçili rapor ve senkronizasyon alarmlarının cihazı uyandırmasını önler ve ekran kapalıyken bunları en az 4 saat erteler. Günlük işleme, su tüketimi önerileri, ana sayfa raporları ve yiyecek/su rozeti güncellemelerini engeller. Adım sayma ve sağlık verisi senkronizasyon işleri etkin kalır |
| ChatGPT | Tüm etkinlikler kapatıldığında yeni konum isteklerini engeller ve raporlamayı sınırlar. Uzak oturum hizmetleri çalışmaya devam eder |
| Speedtest | Zamanlanmış arka plan raporlarını ve analiz işlerini iptal eder, yeni zamanlamaları engeller ve ilgili alarmları en az 6 saat erteler |
| Reddit | Arka plan alarm uyanmalarını azaltır; analizleri, deney senkronizasyonunu ve seçili öneri güncellemelerini engeller |
| X (Twitter) | Arka plan uyanmalarını azaltır; kullanım raporlarını, yüklü uygulama kontrollerini ve analiz temizliğini engeller. Gizliyken veya ekran kapalıyken aynı işin yeniden zamanlanmasını 30 dakikada bir ile sınırlar |
| YouTube ve YouTube (Morphe) | Tanılama yüklemelerini, arka planda oynatma cihazı taramalarını ve arama önerisi indirmelerini engeller. Bildirim kaydı, çevrimdışı videolar ve ayar senkronizasyonu etkilenmez |
| Arka plan GPU ve yerel yığın temizliği (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, Ayarlar, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | Tüm pencereler ekrandan ayrıldıktan 1,5 saniye sonra serbest bırakılmamış GPU dokularını, glif önbelleklerini, gizli işleme bağlamlarını ve boş Scudo yerel yığınını geri kazanır (Google gizli yer paylaşımı pencerelerini de işler) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | Yedi uygulamanın tümünde Android API’leri kullanılarak bütün pencereler gizlendikten 1,5 saniye sonra GPU ve glif önbellekleri temizlenir. Muse (`com.facebook.aura`) FCM bildirimlerini almaya devam eder. |

DevCheck, Pairip kullanır. Vector’da `com.android.systemui` paketini etkinleştirin ve `flar2.devcheck` paketini kapsam dışında bırakın. Varsayılan olarak açık olan bu seçenek, UID önem düzeyi veya ekran durumu değiştiğinde çalışır. SystemUI durdurmadan hemen önce ayarı, UID’yi, önem düzeyini ve görünür görevleri yeniden denetler. DevCheck zorla durdurulunca Shizuku veya Sui, `flar2.devcheck:shzk` yardımcı işlemini sonlandırır.

Govee'nin başlatma korumasıyla çakışmamak için hazırlık yalnızca uygulama başlatmayı tamamladıktan sonra başlar. Bu noktadan önce başlamış keşifler bir sonraki kayıttan itibaren etkilenir.

Govee veya Sesame için Wi-Fi kısıtlamasını açmak, yalnızca mobil veri kullanılırken BLE cihaz keşfini, otomatik kilit açmayı ve benzer işlevleri engelleyebilir. Mevcut Bluetooth bağlantıları kesilmez. Uygulama tarafından iptal edilen keşifler Wi-Fi geri döndüğünde yeniden başlatılmaz.

Desteklenen Samsung cihazlarda Windows ile Bağlantı (Link to Windows), başlatma ve yenileme sırasındaki tekrarlanan sorguları azaltmak için her Samsung MDX özellik kontrolünü aynı işlem içinde en fazla 10 dakika boyunca yeniden kullanır. Bu seçenek varsayılan olarak açıktır; özellik kullanılabilirliğindeki değişikliklerin yansıması 10 dakikaya kadar sürebilir. Ek parametreler içeren istekler ve güncelleme ekranını açan komutlar her zaman normal şekilde çalışır.

Windows ile Bağlantı ayrıca İki Telefon modu durumunu 60 saniye boyunca yeniden kullanabilir ve işlem başına tam harici depolama taramalarını 30 dakikada bir ile sınırlayabilir. Tekil dosya, alt klasör veya çoklu yol taramaları her zaman normal çalışır. Etkin bağlantılar, bildirim senkronizasyonu ve dosya aktarım aralıkları değişmez.

Earpiece EQ ses işleme ve canlılık denetimi aralıkları değişmez. ECOVACS kilidi yalnızca denetleyicinin durduğu doğrulandıktan sonra serbest bırakılır; ekranı kapatmak Matter bağlantılarını koşulsuz olarak sonlandırmaz.

Weathernews düzeltmesi, hook'lar yüklendikten sonraki sensör ayarı değişikliklerinden itibaren geçerli olur ve referansı zaten kaybolmuş zamanlayıcıları kurtarmaz. Simeji'de etkilenen tanılama SDK'sı artık yeni ANR raporları oluşturamaz; yazma, dönüştürme, temalar ve Android'in kendi çökme işleyişi değişmez.

Arka plan GPU ve yerel yığın temizliği yalnızca hedef uygulamanın tüm pencereleri gizlendiğinde çalışır. Arka plan sesi, Pencere İçinde Pencere (PiP), bildirimler ve uygulama durumu korunur. 1,5 saniyelik gecikme, Samsung'un arka plan dondurucusu işlemi askıya almadan önce temizliğin tamamlanmasını sağlar.

LINE'dan YouTube (Morphe)'ye kadar olan 13 uygulama standart Android çerçeve API'lerini kullanır ve uygulama içi kod analizini atlar. Kullanılabilir olan yerlerde GPU temizliği ayrı bir anahtara sahiptir.

İş engelleme etkinleştirildiğinde modül, uygulama başlatılırken WorkManager işleri dahil eşleşen bekleyen işleri de iptal eder. Anahtarı kapatmak iptal edilen işleri geri yüklemez. Güncellemeler veya senkronizasyon gecikiyorsa ilgili seçeneği kapatıp uygulamayı yeniden başlatın.

**v0.9.18 veya daha eski sürümden yükseltenler için** — Pairip / LSPatch kaynaklı başlatma çökmelerini önlemek amacıyla KWGT ve Raincord'u destek listesinden çıkardık. Bu uygulamalardan herhangi biri Vector'da hâlâ seçiliyse App Battery Tools kapsamından işaretini kaldırın.

LANDrop kaynakları yalnızca o ekrana ait motorun kapandığı doğrulandıktan sonra serbest bırakır; arka planda aktarım veya keşif sırasında asla serbest bırakmaz. Continuity Service düzeltmesi, özgün durdurma isteğinin sonuna kadar tamamlanmasını sağlar.

Sabit bir pil veya bellek tasarrufu yüzdesi garanti edilmez. Geçmiş test notları için [0.5.0 uygulama ve doğrulama kaydına (Japonca)](testing-0.5.0.md) bakın.

## Zombi işlem algılayıcı ve görev sonlandırıcı

**Zombiler** sekmesi, yinelenen eski Shizuku/root yardımcı hizmetlerini, üst uygulaması kapanmış yetim yardımcı hizmetleri ve işletim sisteminin defunct (zombi) işlemlerini isteğe bağlı olarak tarar ve bunları tek tek veya topluca durdurmanıza olanak tanır.

- Yalnızca sekmeyi açtığınızda veya yenilediğinizde çalışır; arka planda yoklama yapmaz.
- `system_server`, Shizuku, Sui ve Vector gibi temel sistem arka plan programları yanlışlıkla sonlandırmaya karşı her zaman korunur.
- KernelSU veya uyumlu bir root yöneticisi üzerinden verilmiş root (`su`) erişimi gerektirir.

## Digi Police ayarları

**Bölge bildirimlerini al (エリア通知を受信する)** kapalıyken konum hizmetinin çalışmasını engeller. Bölge bildirimi hizmeti sona erdiğinde, bu hizmet tarafından kaydedilen konum alıcıları da serbest bırakılır. Ayar açıkken istek aralıkları, doğruluk, haritalar ve arama engelleme özgün davranışlarını korur.

## Kurulum

1. Kararlı sürümü kurun. Vector içinde modülü ve kullanmak istediğiniz uygulamaların kapsamlarını etkinleştirin.
2. App Battery Tools içinde **Durum** sekmesini açın ve analizin tamamlandığını doğrulayın.
3. Hedef uygulamaları yeniden başlatın. İşletim sistemini yeniden başlatmak gerekmez.

**Uygulamalar** sekmesinde genel bir anahtar ve uygulamaya özel anahtarlar yer alır. Windows ile Bağlantı'nın yedi seçeneğini, Simeji'nin ANR izleme ve bellek temizliğini ve Dynamic Island seçeneklerini bağımsız olarak açıp kapatabilirsiniz. Değişiklikleri uygulamak için ilgili uygulamayı yeniden başlatın. Modül SystemUI’ye yüklüyse Güvenli Klasör’deki MicroG ve DevCheck ayarları hemen uygulanır.

### Çökme koruması (CrashGuard)

Bir hedef uygulama açıldıktan kısa süre sonra art arda çökerse CrashGuard (`AppCrashGuard`), etkilenen işlemde hook kaydını otomatik olarak engeller. **Durum** sekmesi, hook'ları engellenen uygulamaları listeler.

Nedeni çözdükten sonra **Durum** sekmesinde **CrashGuard & analiz önbelleğini sıfırla** öğesine dokunarak tüm hedef uygulamalar için koruma durumunu ve modülün hook keşif önbelleğini temizleyebilir ve keşfi yeniden başlatabilirsiniz. Her hedef uygulama kendi çağıran (caller) önbelleğini korur. Analizin tamamlanmasını bekleyin, ardından daha önce engellenen uygulamaları yeniden başlatın.

Modül sürümü, hedef uygulama sürümü veya işletim sistemi derlemesi değiştiğinde CrashGuard bir sonraki başlatmada ilgili koruma durumunu otomatik olarak sıfırlar.

### Görünüm, diller ve lisanslar

Ayar ekranı Material 3 tasarımını kullanır. Desteklenen cihazlarda **Hakkında** sekmesinden **Material You** anahtarını açarak duvar kağıdınızla uyumlu Dynamic Color'ı kullanabilir veya kapatarak varsayılan mavi temaya geçebilirsiniz; değişiklikler anında uygulanır. Diğer cihazlar varsayılan mavi temayı kullanır.

Uygulama arayüzü **10 dili** destekler — Türkçe, İngilizce, Japonca, Korece, Basitleştirilmiş Çince, Geleneksel Çince, Rusça, Portekizce (Brezilya), Endonezce ve İspanyolca — ve Android 13+ uygulama başına dil ayarlarıyla (`locales_config.xml`) uyumludur.

**Hakkında** sekmesinden **Açık kaynak lisansları** bölümünü açarak uygulamanın kendisini ve kullandığı açık kaynak kitaplıklarını tek bir tam ekran listede görebilirsiniz. Ad, lisans, kimlik veya sürüme göre arama yapabilir ve herhangi bir kaydı açarak lisans metnini kopyalayabilirsiniz.

## Arka plan çalışması

Modül uygulamasının kendisinde yerleşik hizmet, periyodik zamanlayıcı, alarm veya zamanlanmış görev bulunmaz. Hook'lar hedef uygulamaların içinde çalışır. İlk keşif ve Binder üst veri iş parçacıkları boşa düştükten bir saniye sonra kapanır; zombi işlem taramaları yalnızca isteğe bağlı çalışır. Android işlemi önbellekte tutabilir, ancak periyodik izleme yapılmaz.

Her hedef uygulama için DexKit hook keşif sonuçları (eşleşme bulunmayanlar dahil) yalnızca modülün özel verilerinde saklanır. Keşif ilk kullanımda çalışır ve modül, hedef uygulama ya da işletim sistemi güncellemesi, keşif kuralı değişikliği veya manuel sıfırlama sonrasında tekrarlanır. Keşif kesintiye uğrarsa modül toplamda en fazla üç deneme yapar.

Çağıran analizi gerektiren uygulamalarda modül, derleyici optimizasyonlarının hook'ları atlamasını önlemek için hedef uygulama içinde hangi yöntemlerin hook uygulanan yöntemleri çağırdığını denetler. Sonuçları hedef uygulamanın kod önbelleğinde saklar ve yalnızca bu sonuçlar yeniden kullanılamadığında ayrı bir iş parçacığında tarama yapar. Normal hook geri çağrıları hiçbir zaman DEX dosyalarını taramaz.

## Uyumluluk ve sınırlamalar

APK boyutunu küçültmek için yayın derlemesi R8 kod ve kaynak küçültme kullanır, yalnızca `arm64-v8a` ABI'sini destekler ve yalnızca desteklenen 10 dil paketini (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`) içerir.

Digi Police yolları 3.7.0 sürümünde doğrulanmıştır. DexKit, Java hizmeti ile konum kaydı/temizleme eşleşmelerinin türlerini, anlamını ve tekilliğini doğrular. Ayarlar Dart ile yazıldığı için kapalı durum denetimi yalnızca doğrulanmış AOT sürümlerinde etkinleştirilir. Ayar modeli değişirse başlatma engellemesi atlanır ve durum ekranında bunun nedeni açıklanır. Gerekli bildirimleri bastırmak için eski ayar değerleri kullanılmaz.

Kazanç, gereksiz konum belirlemenin aksi halde ne kadar süre çalışacağına bağlıdır. Sabit bir tasarruf oranı garanti edilmez.

Kaynak kodu [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools) adresinde herkese açıktır.

Geliştirici bilgileri: [Geliştirme (Japonca)](development.md), [Sürüm dağıtımı (Japonca)](releasing.md) ve [inceleme dizini](investigation/README.en.md).

[Build environment / Derleme ortamı](build-environment.md)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
