# CTS Fast

App Android (Kotlin) mở **Circle to Search** nhanh nhất có thể trên máy không root, viết cho vivo X200 Pro mini bản nội địa (OriginOS, Android 15). App có đo độ trễ để biết thời gian bị mất ở đâu.

Cơ chế gọi CTS lấy từ [MiCTS](https://github.com/parallelcc/MiCTS) (GPL-3.0). App gọi `IVoiceInteractionManagerService.showSessionFromSession` qua binder `voiceinteraction`, dùng `org.lsposed.hiddenapibypass`. Vì vậy project này cũng dùng giấy phép **GPL-3.0** (xem `LICENSE`).

## Điều kiện

- Đã cài **Google app** (`com.google.android.googlequicksearchbox`) bản mới nhất.
- Google được đặt làm **trợ lý số mặc định**. App kiểm tra điều này trong Settings và có nút mở trang chọn.

## Cấu trúc

| Package | Nội dung |
|---|---|
| `trigger/` | `CtsTrigger`: resolve và cache binder, proxy, `Method`; chọn overload `showSessionFromSession` lúc chạy. Ngoài ra có `TriggerConfig` (SharedPreferences) và `TriggerSource` |
| `entry/` | `TriggerActivity` (LAUNCHER, `Theme.NoDisplay`), `CtsTileService`, `TriggerAccessibilityService`, `TriggerRunner` (luồng chung, đo đạc, rung, toast) |
| `settings/` | `SettingsActivity` và `SettingsScreen` viết bằng Compose. Chỉ dùng cho cài đặt, không nằm trên đường trigger |
| `diagnostics/` | `ProcessClock` (mốc thời gian, cold/warm), `TriggerHistory` (20 lần gần nhất), `SystemChecks` (trợ lý mặc định, Google app, pin, trợ năng) |

Đây là các package nằm trong một module `:app`, không phải Gradle module riêng. Lúc chạy kết quả giống hệt (R8 gộp tất cả vào một dex), còn build thì đơn giản hơn.

### Cách gọi CTS và overload

- Code miễn hidden-API cho đúng interface `IVoiceInteractionManagerService` (`HiddenApiBypass.addHiddenApiExemptions`), rồi liệt kê mọi method tên `showSessionFromSession` bằng reflection thường. Nếu cách này không ra kết quả, code chuyển sang `HiddenApiBypass.getDeclaredMethods`. Trên emulator, cách này đo được nhanh hơn việc dùng thẳng `HiddenApiBypass.getDeclaredMethods`. Code ưu tiên overload có 4 tham số trên API 34+ và 3 tham số dưới API 34, rồi chọn overload có kiểu khớp nhất với `(IBinder, Bundle, int, String)`. Tham số được điền theo kiểu: token `null`, `Bundle` args, `int` đầu tiên là flags, `String` đầu tiên là attribution tag. Nếu ROM thêm tham số khác, các tham số đó nhận giá trị mặc định.
- Chữ ký tìm được và tất cả ứng viên được ghi vào log `CTSFast` một lần, ngay khi resolve.
- Bundle gồm `invocation_time_ms = SystemClock.elapsedRealtime()` và `omni.entry_point`: 1 khi mở app hoặc test, 2 khi gọi từ tile, 3 khi gọi từ trợ năng.
- Nếu hàm trả `false` hoặc ném exception, trigger được tính là thất bại. App hiện Toast kèm gợi ý và không crash. Nếu gặp `DeadObjectException`, app bỏ cache và thử lại một lần.

### Tối ưu tốc độ

- `TriggerActivity` kế thừa `android.app.Activity` thuần (không AndroidX), không có layout. Nó gọi trigger ngay đầu `onCreate`, trước cả `super.onCreate`, rồi `finish()` trước `onResume` và tắt animation.
- Delay bằng 0 thì không có sleep, Handler hay coroutine nào. Delay lớn hơn 0 (tile) dùng `SystemClock.sleep` ngay trong `onCreate`. Activity NoDisplay buộc phải `finish()` trước `onResume`, nên không thể chờ bất đồng bộ, và main thread của app lúc đó cũng không có việc gì khác.
- `Application.onCreate` không làm gì trên main thread ngoài việc ghi một mốc thời gian và bắt đầu load SharedPreferences (load chạy bất đồng bộ). Nó có khởi một thread nền `cts-prewarm` để resolve cache. Thread này chạy song song với đoạn hệ thống tạo activity, nên khi `TriggerActivity.onCreate` chạy thì phần lớn việc resolve đã xong. Đo trên emulator khi cold start: thời gian chờ resolve giảm từ trung vị khoảng 130 ms xuống khoảng 40 ms. Main thread không bị chặn, chỉ chờ lock nếu thread nền chưa resolve xong.
- Đã gỡ toàn bộ `androidx.startup.InitializationProvider` (`tools:node="remove"`). `ProfileInstaller` được gọi thủ công khi mở Settings.
- Có kèm baseline profile (`app/src/main/baseline-prof.txt`) cho các class trên đường trigger.
- `CtsTileService.onStartListening` resolve sẵn cache, vì SystemUI bind tile khi panel mở, tức là trước lúc bạn bấm.
- `TriggerAccessibilityService` resolve cache trong `onServiceConnected`. Process luôn sống khi service được bật. Khi bấm nút hoặc phím tắt trợ năng, CTS được gọi thẳng từ service mà không mở activity nào.

## Build

Cần JDK 17+ (JBR đi kèm Android Studio là dùng được) và Android SDK (compileSdk 36).

```bash
# Windows (Git Bash) – dùng JBR của Android Studio
export JAVA_HOME="D:/Android Studio/setup/jbr"
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

R8 được bật (`isMinifyEnabled` và `isShrinkResources`). Keep rule nằm trong `app/proguard-rules.pro`. Log `CTSFast` được **giữ lại** trong bản release.

**Ký APK:** nếu ở thư mục gốc có `keystore.properties` (gồm `storeFile`, `storePassword`, `keyAlias`, `keyPassword`) thì release được ký bằng key đó. Nếu không có, release được ký bằng debug key để vẫn cài được ngay.

## Cài qua ADB

```bash
adb install -r app/build/outputs/apk/release/app-release.apk

# Khuyến nghị: biên dịch AOT ngay để giảm cold start (đo trước và sau lệnh này để so sánh)
adb shell cmd package compile -m speed -f com.ctsfast
```

App cài qua ADB không có profile cài sẵn như app tải từ Play. Vì vậy lệnh `compile -m speed` là cách giảm thời gian cold start nhiều nhất. Mỗi lần cài lại APK cần chạy lại lệnh này.

## Cấp quyền và thiết lập trên OriginOS

1. **Trợ lý mặc định:** mở Settings của app (giữ icon → *Cài đặt*), mục *Trợ lý số mặc định* → *Chọn trợ lý mặc định* → chọn Google.
2. **Google app:** đây là yếu tố quyết định tốc độ. Phần lớn độ trễ của CTS nằm ở việc Google app phải khởi động lại hoặc vừa được OriginOS rã đông. Bấm *Mở chi tiết app Google*:
   - Pin: chọn *Không hạn chế* (tắt tối ưu pin).
   - Bật *Tự khởi động* (Auto-start).
   - Cho phép *Chạy nền* (Background activity).
3. **App này** (nếu dùng đường trợ năng): làm tương tự ở *Chi tiết app này* (tắt tối ưu pin, bật tự khởi động), rồi mở đa nhiệm và kéo xuống trên thẻ CTS Fast để **khoá** app, tránh bị dọn khi xoá đa nhiệm.
4. **Dịch vụ trợ năng:** Cài đặt → Trợ năng → *CTS Fast* → bật. Sau đó gán *nút trợ năng* hoặc *phím tắt trợ năng* (giữ hai phím âm lượng).
   - Nếu Android báo "Cài đặt bị hạn chế" (Restricted setting): vào Chi tiết app → menu ⋮ → *Cho phép cài đặt bị hạn chế*, rồi bật lại.
5. **Tile:** kéo Quick Settings → chỉnh sửa → thêm tile *Circle to Search*. Giữ tile để mở Settings. Nếu tile mở CTS lúc panel còn đang thu lại, hãy tăng *Delay của tile* (mặc định 300 ms, chỉnh được từ 0 đến 800 ms).
6. **Gán vào cử chỉ, phím tắt hoặc quả cầu nổi:** dùng tính năng "mở app" của OriginOS (cử chỉ, phím tắt, quả cầu nổi/Smart sidebar) hoặc app bên thứ ba, chọn *CTS Fast*. Khi đó CTS chụp đúng màn hình đang mở.
   > Lưu ý: nếu bấm icon ở màn hình chính, CTS sẽ chụp **launcher**.

Các đường trigger, xếp từ nhanh đến chậm:

1. **Nút nổi** (không cần trợ năng) hoặc nút/phím tắt trợ năng: process luôn sống, không mở activity.
2. Mở app bằng cử chỉ hoặc phím tắt. Thanh cạnh bên của OriginOS mở app chậm từ lần thứ hai; đây là hành vi của OriginOS, không phải của app.
3. Tile: phải chờ panel thu lại.

### Nút nổi (khuyên dùng nếu có app ngân hàng)

Nhiều app ngân hàng Việt Nam từ chối chạy khi có dịch vụ trợ năng ngoài CH Play đang bật. Nút nổi cho tốc độ tương đương trợ năng mà không cần bật trợ năng.

- **Bật:** Settings → *Nút nổi* → *Bật nút nổi*. Lần đầu app sẽ mở trang cấp quyền *Hiển thị trên ứng dụng khác* và hỏi quyền thông báo.
- **Kiểu nút** (Settings → tab *Nút nổi* → *Giao diện*, có ô xem trước):
  - *Thanh mép*: kiểu "edge lighting", một vạch sáng mảnh (3 dp, dài 48 dp ở kích thước 100%) dính sát mép màn hình, mờ dần ở hai đầu, quanh vạch có quầng sáng cùng màu toả nhẹ vào trong. Màu theo màu đã chọn và công tắc *Màu gradient* (màu *Google* chuyển đỏ, vàng, xanh lá, xanh dọc theo vạch). Màu rất sáng như trắng thì quầng sáng đổi thành bóng tối nhẹ để vẫn thấy trên nền sáng. Khi đang kéo, vạch rời mép và toả sáng đều hai bên. Vùng chạm quanh vạch rộng 28 dp, cao 68 dp để dễ bấm.
  - *Bong bóng*: nút tròn kiểu "liquid glass", đường kính 44 dp ở 100%. Thân kính trong suốt, nhìn xuyên được nội dung phía sau. Bên trong là quầng màu toả tròn đều quanh ngôi sao bốn cánh kiểu AI: 4 màu chuyển mượt vòng quanh tâm, đậm ở giữa và nhạt dần ra viền kính. Viền sáng như kính dày, có vệt bóng ở góc trên-trái và ánh phản chiếu ở góc dưới-phải, kèm bóng đổ và quầng màu nhẹ. Android không cho cửa sổ nổi làm mờ nội dung phía sau (và làm mờ liên tục sẽ tốn pin), nên hiệu ứng kính được vẽ tĩnh, không tốn gì khi rảnh. 4 màu của quầng: màu *Google* là 4 màu logo; màu khác khi bật *Màu gradient* là màu đó cùng ba sắc lân cận (xanh lam ra tím, hồng, xanh ngọc như thiết kế mẫu; xanh lá ra xanh ngọc, xanh lam, xanh vàng), khi tắt là các sắc đậm nhạt của chính màu đó.
- **Hiệu ứng kính** (chỉ kiểu bong bóng, mặc định bật): bật là bong bóng "liquid glass" như mô tả ở trên. Tắt thì bong bóng thành hình tròn nền trơn tô bằng màu đã chọn, vẫn có ngôi sao và bóng đổ nhẹ. Nếu đang bật *Màu gradient* thì nền tròn tô dải màu chuyển (màu thường: sáng sang đậm theo đường chéo; màu *Google*: 4 màu logo chuyển vòng quanh tâm), tắt gradient thì là một màu trơn (màu *Google*: 4 mảng màu tách bạch).
- **Vị trí so với mép** (chỉ kiểu bong bóng, -50% đến 50%, mặc định 0%; trước đây tên là *Ẩn vào mép*): dịch bong bóng theo phần trăm đường kính, như nhau cho mép trái và mép phải. 0% là sát mép. Số dương đẩy dần ra ngoài mép để nút chiếm ít chỗ hơn: 50% là khuất đúng một nửa, phần còn lộ ra vẫn bấm được. Số âm kéo dần vào trong màn hình (thấy cả bóng đổ phía mép): -50% là cách mép nửa bong bóng. Cách tính: lượng cửa sổ nằm ngoài mép = lề bóng đổ + phần trăm × đường kính (âm thì cửa sổ lùi vào trong). Giá trị cũ ngoài khoảng (bản trước cho tới 60%) tự kẹp về 50%. Đã kiểm tra trên emulator (kích thước 100%, đường kính 44 dp, khung cửa sổ 147 px), đối xứng tuyệt đối hai mép: 0% → `[949…1096]` / `[-16…131]`; 30% → `[983…1130]` / `[-50…97]`; 50% → tâm bong bóng nằm đúng trên mép; -30% → `[914…1061]` / `[19…166]`, viền cách mép 35 px (30% đường kính). Ô xem trước vẽ bong bóng ở cả hai mép.
- **Vị trí dọc** (cả hai kiểu, 0–100%, mặc định 35%): chiều cao của nút trên màn hình, 0% là ngay dưới thanh trạng thái, 100% là dưới cùng. Nút luôn nằm giữa thanh trạng thái và thanh điều hướng (thanh 3 nút hoặc vạch vuốt Home), không bao giờ đè lên hai thanh này, kể cả khi kéo hay hất mạnh, giống bong bóng chat Messenger. Chiều cao hai thanh (tính cả tai thỏ) lấy theo hệ thống, như khi thanh đang hiện. 100% là ngay trên thanh điều hướng. Kéo thanh trượt thì nút chạy theo ngay. Kéo nút bằng tay hoặc bấm *Đặt lại vị trí nút* trong lúc đang mở trang cài đặt thì thanh trượt cũng tự cập nhật theo.
- **Màu nút:** mặc định là xanh Google. Có màu *Google* (4 màu logo chính thức: xanh `#4285F4`, đỏ `#EA4335`, vàng `#FBBC05`, xanh lá `#34A853`) và thêm 8 màu có sẵn (đen, trắng, đỏ, cam, xanh lá, xanh ngọc, tím, hồng), và tuỳ chọn *Theo hệ thống* (Android 12+) lấy màu nhấn Material You của theme máy, tự đổi khi đổi hình nền hoặc theme. Với màu sáng như trắng, biểu tượng và viền tự chuyển sang màu tối để vẫn nhìn rõ.
- **Màu gradient** (công tắc ngay dưới các ô màu, mặc định tắt), áp dụng cho mọi màu:
  - *Thanh mép*: bật thì vạch sáng tô bằng dải màu chuyển từ trên xuống, từ sắc sáng sang sắc đậm của chính màu đó; màu *Google* chuyển qua 4 màu logo. Tắt thì màu phẳng; màu *Google* thành 4 dải tách bạch (đỏ, vàng, xanh lá, xanh).
  - *Bong bóng*: luôn là kính với quầng 4 màu toả tròn đều. Bật thì 4 màu là màu đó và ba sắc lân cận (nhiều màu); tắt thì là các sắc đậm nhạt của một màu. Màu *Google* luôn là 4 màu logo, đặt như biểu tượng "G" (xanh bên phải, xanh lá dưới, vàng trái, đỏ trên).
  - Ô xem trước dùng đúng đoạn mã vẽ của nút thật, nên luôn giống hệt nút sẽ hiện.
- **Dùng:**
  - Chạm để mở CTS.
  - Giữ để mở Settings.
  - Kéo để di chuyển; khi thả, nút lướt vào mép theo kiểu lò xo (nảy nhẹ, giống bong bóng chat Messenger) chứ không nhảy thẳng vào. Hất sang trái/phải thì nút bay về mép phía đó; hất lên/xuống thì nút trôi thêm theo đà rồi mới dừng. Thả chậm thì nút về mép gần nhất.
  - Kéo xuống để tắt, giống bong bóng chat Messenger: khi bắt đầu kéo, dấu X hiện ở cuối màn hình. Kéo nút lại gần thì nút tự hít vào dấu X (rung nhẹ, X to ra và chuyển đỏ; nút co giãn cho cao bằng 80% vòng X dù đặt kích thước nào, và mờ đi còn 70%); thả tay lúc đó là nút nổi tắt hẳn, như bấm *Tắt* trên thông báo. Kéo ra xa thì nút rời X. Không cần kéo tới tận nơi: hất mạnh nút xuống *nhắm thẳng* vào X (như bong bóng hội thoại của Android) thì nút tự bay vào X rồi tắt. Phải hất đủ nhanh (từ 2.000 dp/giây) và đường bay phải đi qua sát X (lệch tối đa 48 dp), nên kéo nhanh hay hất chéo lệch hướng thì nút chỉ lướt về mép như thường. Áp dụng cho cả *Thanh mép* lẫn *Bong bóng*. Vị trí đã lưu không đổi, nên bật lại nút sẽ hiện đúng chỗ cũ. Không muốn thì tắt công tắc *Kéo xuống dấu X để tắt* (Settings → *Nút nổi* → *Hành vi*, mặc định bật): khi đó kéo chỉ để di chuyển nút, không hiện dấu X.
- **Tắt khi không dùng (đỡ pin):**
  - kéo nút xuống dấu X ở cuối màn hình (xem trên; nếu công tắc *Kéo xuống dấu X để tắt* đang bật);
  - nút *Tắt* trên thông báo;
  - ô *Nút nổi CTS* trong Quick Settings / Trung tâm điều khiển: bấm để bật hoặc tắt. Khi bật, app thử khởi động nút ngay tại chỗ (bảng điều khiển vẫn mở); chỉ khi hệ thống không cho thì mới qua một màn hình ẩn (bảng điều khiển sẽ thu lại).
    - Thêm ô nhanh: Settings → *Nút nổi* → *Thêm ô bật/tắt vào Trung tâm điều khiển*. Nút này dùng `StatusBarManager.requestAddTileService` (Android 13+); hệ thống hiện hộp thoại "Thêm ô?" và bạn chỉ cần đồng ý.
    - Nếu ROM không hỗ trợ hộp thoại này: mở Trung tâm điều khiển → biểu tượng bút (chỉnh sửa) → tìm ô *Nút nổi CTS* (hoặc *Circle to Search*) rồi kéo lên. Trên OriginOS, ô của app bên thứ ba có thể nằm ở cuối danh sách; nếu không thấy, hãy mở app một lần hoặc khởi động lại máy.
  - giữ icon app → *Bật/tắt nút nổi*;
  - công tắc trong Settings.
- **Pin:** khi bật, app chạy một foreground service nhưng không có timer, không quét, không giữ wakelock; nó chỉ giữ app trong bộ nhớ. Android bắt buộc service này phải có một thông báo thường trực. Tắt nút là giải phóng hoàn toàn.
  - Đo bằng `scripts/idlecost.sh` trên emulator (bản 1.4, nút đang bật, rảnh 120 s): 0 ms CPU, 0 khung hình vẽ lại, 0 wakelock, 0 alarm, 0 job; RAM khoảng 17.6 MB.
  - Sau khi mở màn hình Settings, RAM lên khoảng 28 MB. Phần tăng thêm chủ yếu là mã chương trình được map từ file (hệ thống có thể thu hồi bất cứ lúc nào) và cache vẽ giao diện; Java heap chỉ khoảng 2 MB.
  - Chi phí còn lại là một lớp hiển thị nhỏ mà hệ thống phải ghép lên màn hình, không đáng kể.
- **Ẩn khỏi ảnh chụp:** mặc định, khi bấm nút app vẽ một khung hình trống. Nó dùng `AttachedSurfaceControl.applyTransactionOnDraw` kèm `addTransactionCommittedListener` (API 33+), và chỉ gọi CTS sau khi SurfaceFlinger xác nhận khung hình đó đã được áp dụng. Thường mất khoảng 1–2 khung hình; nếu sau 200 ms vẫn chưa có xác nhận thì vẫn gọi. Bản 1.2 chỉ chờ cố định 2 khung hình sau khi đặt window alpha = 0, và trên emulator CTS vẫn chụp dính nút; bản 1.3 đã kiểm chứng ảnh CTS chụp không còn nút. Sau thời gian *Hiện lại nút sau khi bấm* (mặc định 3 s), nút mới hiện lại. Nếu lúc đó CTS vẫn đang mở, nút sẽ nằm đè lên giao diện CTS; tăng thời gian này, hoặc bật *Hiện lại nút khi CTS đóng*.
  - **Hiện lại nút khi CTS đóng** (mặc định bật, nhưng chỉ có tác dụng khi đã cấp quyền bên dưới): nút ẩn suốt lúc CTS mở và hiện lại ngay khi CTS đóng. CTS chạy như một activity của Google app (`LensientActivity`, mở qua `GoogleAppGatewayActivity`). App đọc sự kiện activity của hệ thống (`UsageStatsManager.queryEvents`) để thấy activity đó được mở rồi bị đóng, nên cần quyền *Truy cập dữ liệu sử dụng* (Usage access) do bạn tự cấp trong Cài đặt. Không có API báo sự kiện này cho app thường, nên app kiểm tra 4 lần/giây, nhưng chỉ trong lúc nút đang ẩn; khi rảnh vẫn không có timer nào. Nếu sau 8 s không thấy CTS mở (gọi lỗi, ROM khác), hoặc CTS mở quá 10 phút, nút vẫn hiện lại. Khi chưa có quyền, app dùng thời gian cố định như cũ.
    - Đã kiểm thử trên emulator API 37: CTS mở 7 s rồi đóng bằng Back (nút ẩn suốt, hiện lại ngay khi hiệu ứng đóng của CTS kết thúc); CTS mở trên chính Google app; bấm một kết quả mở sang Chrome (nút hiện lại khi Chrome lên). Thu hồi quyền thì quay về thời gian cố định.
    - Nếu từ CTS bạn mở một trang ngay trong Google app, app coi như CTS vẫn mở và nút chờ tới khi bạn rời Google app.
    - Không dùng thanh trạng thái/điều hướng để nhận biết được, vì chúng vẫn hiện khi CTS mở.
  - Nếu gọi CTS thất bại, nút hiện lại ngay (không chờ).
- **Tự bật lại** sau khi khởi động lại máy hoặc cập nhật app, nếu lần trước bạn để nút bật. Trên OriginOS cần bật *Tự khởi động* cho CTS Fast thì tính năng này mới chạy.
  - Nếu hệ thống buộc dừng app (force-stop, OriginOS dọn dẹp), nút sẽ tự bật lại vào lần tới bạn mở CTS bằng icon hoặc tile, hoặc mở Settings. Lúc đó app đang ở foreground nên Android cho phép khởi động lại service.
  - Từ Android 15, hệ thống gửi lại `BOOT_COMPLETED` khi app vừa bị buộc dừng được mở lại. App cũng thử bật lại nút từ tín hiệu này, nhưng đôi khi Android không cho; app chỉ ghi một dòng cảnh báo rồi chờ lần mở tiếp theo.
- **Với app ngân hàng:** đa số chỉ tự ẩn nút nổi khi bạn đang ở trong app của họ, không chặn hẳn. Bạn nên kiểm tra lại với app ngân hàng mình dùng.

## Đo độ trễ

### Phía app (log `CTSFast` và mục "Lịch sử trigger")

Mỗi lần trigger, app ghi một dòng log:

```
CTSFast: source=APP cold=true procStart=… procStartRequested=… appOnCreate=… proc->t0=85ms requested->t0=140ms
         t0=… t1=… t2=… t1-t0=12ms (delay=0 resolve=9) t2-t1=6ms ok=true sig=showSessionFromSession(IBinder,Bundle,int,String)
```

- `t0`: lúc entry point bắt đầu chạy (`Activity.onCreate`, callback của tile/trợ năng, hoặc nút Test).
- `proc->t0` / `requested->t0` (chỉ có khi cold start): thời gian từ lúc process được fork (hoặc được yêu cầu khởi động, API 33+) đến `t0`. Đây là chi phí cold start của chính app.
- `t1 − t0`: thời gian từ `t0` đến ngay trước khi gọi binder. Gồm đọc cấu hình, `delay` cấu hình và `resolve` (chỉ ở lần đầu trong process).
- `t2 − t1`: thời gian gọi binder vào system_server.
- Mỗi lần resolve (một lần cho mỗi process) có thêm một dòng `resolved showSessionFromSession(...) via ... (getService=… asInterface=… methodLookup=…)`. Dòng này liệt kê mọi chữ ký có trên ROM và chi tiết thời gian của từng bước resolve.
- `cold`: process được tạo ra cho chính lần trigger này. Ngược lại là `warm` (process đã sống trước đó, ví dụ vì service trợ năng hoặc tile).

Settings → *Lịch sử trigger* hiển thị 20 lần gần nhất với nguồn, cold/warm, `t1−t0`, `t2−t1` và trạng thái thành công/thất bại.

`t2` chỉ là lúc system_server nhận lệnh. **Thời gian Google dựng giao diện CTS diễn ra sau mốc này** và phải đo bằng logcat.

### Phía Google

```bash
adb logcat | grep -iE "omni|CTSFast|VoiceInteraction"
# Windows PowerShell:
adb logcat | Select-String -Pattern "omni|CTSFast|VoiceInteraction"

# Để so trực tiếp với t0/t1/t2 (là SystemClock.uptimeMillis = CLOCK_MONOTONIC), in log theo đồng hồ monotonic:
adb logcat -v monotonic | grep -iE "omni|CTSFast|VoiceInteraction"
```

Với `-v monotonic`, cột thời gian của logcat (tính bằng giây) dùng cùng đồng hồ với `t2/1000`. Lấy thời điểm các dòng `omni`/`VoiceInteraction` của Google trừ đi `t2` là ra thời gian Google mất để xử lý. Nên so sánh hai trường hợp:

- **Google đang warm:** vừa dùng Google xong rồi trigger.
- **Google bị đóng băng:** xoá đa nhiệm hoặc để máy nghỉ vài phút rồi trigger.

Mục *Kiểm tra Google* trong Settings cho biết Google có bị force-stop không, có được bỏ qua tối ưu pin không, và Google có đang chạy hay không. Từ Android 5.1, app bên thứ ba không xem được tiến trình của app khác, nên mục "đang chạy" thường hiện *không xác định*.

Nếu muốn đo cold start của app một cách sạch:

```bash
adb shell am force-stop com.ctsfast
adb shell am start -W -n com.ctsfast/.entry.TriggerActivity

# Hoặc chạy N lần liên tiếp (script tự cài APK và biên dịch AOT, rồi in các dòng CTSFast):
bash scripts/coldbench.sh 5

# Đo app tốn gì khi rảnh (ví dụ lúc nút nổi đang bật): CPU, số khung hình vẽ lại, wakelock, alarm, job, RAM
bash scripts/idlecost.sh 120
```

Thread prewarm trong `CtsApp.kt` mới chỉ được đo trên emulator x86. Để so sánh trên máy thật, hãy xoá dòng `Thread(CtsTrigger::prepare, "cts-prewarm").start()`, build lại, chạy `coldbench.sh`, rồi so cột `resolve` của hai bản.

### Nhận biết lỗi

| Dấu hiệu | Nguyên nhân / cách xử lý |
|---|---|
| Log Google có `Omni invocation failed: not enabled` | Lệnh đã tới Google nhưng Google chưa bật CTS cho máy hoặc tài khoản này (thường là do server-side flag, vùng, hoặc phiên bản Google). Lỗi này **không** nằm ở app. Lỗi có thể chỉ tạm thời khi Google vừa khởi động hoặc vừa cập nhật, lúc cấu hình chưa đồng bộ xong: hãy mở Google app một lần, chờ vài phút rồi thử lại. Nếu vẫn lỗi, hãy cập nhật Google app, đổi ngôn ngữ/vùng sang tiếng Anh/Mỹ rồi thử lại. |
| `CTSFast … showSessionFromSession returned false` | VoiceInteractionManagerService từ chối lệnh. Thường do trợ lý mặc định không phải Google. |
| `CTSFast … trigger failed` kèm `NoSuchMethodException` | ROM không có method này hoặc đã đổi tên. Xem dòng `resolved …; candidates: …` để biết các chữ ký có trên máy. |
| `SecurityException` khi gọi | ROM chặn caller. Hãy thử đổi *Attribution tag* hoặc *Flags* trong Settings → mục Thử nghiệm. |

## Đã kiểm thử

Kiểm thử trên emulator Android 17 (API 37, image Play Store, Google app 17.11), bản release đã biên dịch AOT:

| Đường gọi | t1−t0 | t2−t1 | Ghi chú |
|---|---|---|---|
| Mở app, cold start | 32–97 ms (gồm chờ resolve 25–84 ms) | 2–39 ms | `proc->t0` khoảng 30–80 ms |
| Mở app, warm | ~0–13 ms | 1–14 ms | |
| Tile | 301 ms (= delay 300) | 4 ms | process đã warm nhờ `onStartListening` |
| Nút trợ năng | 0 ms | 1 ms | không mở activity nào |
| Nút nổi (ẩn khỏi ảnh chụp) | 19–25 ms (gồm ~2 khung hình chờ ẩn) | 3–14 ms | nhanh đều ở mọi lần bấm, không mở activity |
| Thất bại (không có VIS) | — | 1 ms | `ok=false`, có Toast, không crash |

Số liệu emulator dao động nhiều, chỉ dùng để so sánh tương đối.

- Vài lần gọi đầu, ngay sau khi emulator khởi động, Google log `Omni invocation failed: not enabled`. Ở lần gọi đầu tiên đó (Google cold), từ `t2` đến khi Google log `Trying to handover invocation into Omni` mất khoảng 3 giây, nghĩa là phần chậm nằm ở phía Google.
- Các lần gọi sau đó (nút trợ năng), Google đã mở activity omnient/Lens (`…omnient.host.invocation.lensient.VisProcessSplitEntrypoint`). Lỗi `not enabled` vì vậy có thể chỉ là tạm thời, trong lúc Google đồng bộ cấu hình sau khi vừa khởi động hoặc vừa cập nhật.

**Chưa kiểm thử trên vivo X200 Pro mini/OriginOS:** hành vi kill/freeze của OriginOS, phím tắt trợ năng bằng phím âm lượng, độ rung, và việc OriginOS có cho đọc `Settings.Secure` hay không.

## Settings

Màn hình Settings dựng theo kiểu cài đặt hệ thống OriginOS. Trang chính có thẻ *Sẵn sàng?* (checklist kèm nút *Test trigger*) và hai nhóm mục dạng danh sách. Mỗi mục có icon màu, tên được tự xuống dòng, một dòng trạng thái và mũi tên ›. Bấm vào một mục sẽ mở trang con; nút ← hoặc phím Back đưa về trang chính.

| Mục | Nội dung |
|---|---|
| **Nút nổi** | Bật/tắt và quyền; giao diện (kiểu nút, xem trước, kích thước, độ đậm, đặt lại vị trí); hành vi (ẩn khỏi ảnh chụp, hiện lại khi CTS đóng hoặc sau thời gian cố định, tự bật sau khi khởi động) |
| **Trợ lý & Google app** | Trợ lý mặc định, tình trạng Google app, các nút mở cài đặt tương ứng |
| **Khi gọi CTS** | Rung, delay khi mở app, delay của tile |
| **Trợ năng & chạy nền** | Dịch vụ trợ năng (không bắt buộc), tối ưu pin |
| **Lịch sử trigger** | 20 lần gọi gần nhất |
| **Hướng dẫn** | Các cách gọi CTS, cách mở Settings, cách đo độ trễ |
| **Nâng cao** | Attribution tag, flags, khôi phục mặc định |

Giữ nút nổi hoặc chạm vào thông báo của nút nổi sẽ mở thẳng trang *Nút nổi*.

Các tuỳ chọn:

- Delay khi mở app (mặc định 0 ms) và delay của tile (mặc định 300 ms), mỗi delay chỉnh được từ 0 đến 800 ms.
- Rung nhẹ khi thành công (`EFFECT_CLICK`), **mặc định tắt**.
- Attribution tag (mặc định `hyperOS_home`, để trống nghĩa là `null`) và flags (mặc định 7).
- Nút *Test trigger*.
- Các cách mở Settings: giữ icon → *Cài đặt* (app shortcut), giữ tile, hoặc nút cài đặt trong trang dịch vụ trợ năng.

## Giấy phép

GPL-3.0-or-later. Cơ chế gọi CTS được tham khảo từ MiCTS © parallelcc, GPL-3.0.
