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
| `entry/` | `TriggerActivity` (`Theme.NoDisplay`, launcher mở qua các alias `.icon.*`), `CtsTileService`, `bubble/` (nút nổi), `TriggerRunner` (luồng chung, đo đạc, rung, toast) |
| `settings/` | `SettingsActivity` và `SettingsScreen` viết bằng Compose. Chỉ dùng cho cài đặt, không nằm trên đường trigger |
| `diagnostics/` | `ProcessClock` (mốc thời gian, cold/warm), `TriggerHistory` (20 lần gần nhất), `SystemChecks` (trợ lý mặc định, Google app, pin) |

Đây là các package nằm trong một module `:app`, không phải Gradle module riêng. Lúc chạy kết quả giống hệt (R8 gộp tất cả vào một dex), còn build thì đơn giản hơn.

### Cách gọi CTS và overload

- Code miễn hidden-API cho đúng interface `IVoiceInteractionManagerService` (`HiddenApiBypass.addHiddenApiExemptions`), rồi liệt kê mọi method tên `showSessionFromSession` bằng reflection thường. Nếu cách này không ra kết quả, code chuyển sang `HiddenApiBypass.getDeclaredMethods`. Trên emulator, cách này đo được nhanh hơn việc dùng thẳng `HiddenApiBypass.getDeclaredMethods`. Code ưu tiên overload có 4 tham số trên API 34+ và 3 tham số dưới API 34, rồi chọn overload có kiểu khớp nhất với `(IBinder, Bundle, int, String)`. Tham số được điền theo kiểu: token `null`, `Bundle` args, `int` đầu tiên là flags, `String` đầu tiên là attribution tag. Nếu ROM thêm tham số khác, các tham số đó nhận giá trị mặc định.
- Chữ ký tìm được và tất cả ứng viên được ghi vào log `CTSFast` một lần, ngay khi resolve.
- Bundle gồm `invocation_time_ms = SystemClock.elapsedRealtime()` và `omni.entry_point`: 1 khi mở app hoặc test, 2 khi gọi từ tile, 3 khi gọi từ nút nổi. Với *Nâng cao → Nút nổi gọi CTS như mở app*, nút nổi mở đúng activity của icon app (app lên tiền cảnh) và gửi 1 như mở app: cho ROM chặn lệnh gọi từ dịch vụ nền hoặc không nhận mã 3 (gặp trên OnePlus ColorOS: icon mở được CTS, nút nổi thì không). Chậm hơn một chút.
- Nếu hàm trả `false` hoặc ném exception, trigger được tính là thất bại. App hiện Toast kèm gợi ý và không crash. Nếu gặp `DeadObjectException`, app bỏ cache và thử lại một lần.

### Tối ưu tốc độ

- `TriggerActivity` kế thừa `android.app.Activity` thuần (không AndroidX), không có layout. Nó gọi trigger ngay đầu `onCreate`, trước cả `super.onCreate`, rồi `finish()` trước `onResume` và tắt animation.
- Delay bằng 0 thì không có sleep, Handler hay coroutine nào. Delay lớn hơn 0 (tile) dùng `SystemClock.sleep` ngay trong `onCreate`. Activity NoDisplay buộc phải `finish()` trước `onResume`, nên không thể chờ bất đồng bộ, và main thread của app lúc đó cũng không có việc gì khác.
- `Application.onCreate` không làm gì trên main thread ngoài việc ghi một mốc thời gian và bắt đầu load SharedPreferences (load chạy bất đồng bộ). Nó có khởi một thread nền `cts-prewarm` để resolve cache. Thread này chạy song song với đoạn hệ thống tạo activity, nên khi `TriggerActivity.onCreate` chạy thì phần lớn việc resolve đã xong. Đo trên emulator khi cold start: thời gian chờ resolve giảm từ trung vị khoảng 130 ms xuống khoảng 40 ms. Main thread không bị chặn, chỉ chờ lock nếu thread nền chưa resolve xong.
- Đã gỡ toàn bộ `androidx.startup.InitializationProvider` (`tools:node="remove"`). `ProfileInstaller` được gọi thủ công khi mở Settings.
- Có kèm baseline profile (`app/src/main/baseline-prof.txt`) cho các class trên đường trigger.
- `CtsTileService.onStartListening` resolve sẵn cache, vì SystemUI bind tile khi panel mở, tức là trước lúc bạn bấm.
- Nút nổi giữ process luôn sống trong lúc bật. Khi chạm nút, CTS được gọi thẳng từ service của nút mà không mở activity nào.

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
3. **App này** (giữ nút nổi sống): làm tương tự ở *Chi tiết app này* (tắt tối ưu pin, bật tự khởi động), rồi mở đa nhiệm và kéo xuống trên thẻ CTS Fast để **khoá** app, tránh bị dọn khi xoá đa nhiệm.
4. **Tile:** kéo Quick Settings → chỉnh sửa → thêm tile *Circle to Search*. Giữ tile để mở Settings. Nếu tile mở CTS lúc panel còn đang thu lại, hãy tăng *Chờ khi gọi từ ô Circle to Search* (trang *Khi gọi CTS*) (mặc định 300 ms, chỉnh được từ 0 đến 800 ms).
5. **Gán vào cử chỉ, phím tắt hoặc quả cầu nổi:** dùng tính năng "mở app" của OriginOS (cử chỉ, phím tắt, quả cầu nổi/Smart sidebar) hoặc app bên thứ ba, chọn *CTS Fast*. Khi đó CTS chụp đúng màn hình đang mở.
   > Lưu ý: nếu bấm icon ở màn hình chính, CTS sẽ chụp **launcher**.

Các đường trigger, xếp từ nhanh đến chậm:

1. **Nút nổi**: process luôn sống, không mở activity.
2. Mở app bằng cử chỉ hoặc phím tắt. Thanh cạnh bên của OriginOS mở app chậm từ lần thứ hai; đây là hành vi của OriginOS, không phải của app.
3. Tile: phải chờ panel thu lại.

### Nút nổi (khuyên dùng nếu có app ngân hàng)

Nhiều app ngân hàng Việt Nam từ chối chạy khi có dịch vụ trợ năng ngoài CH Play đang bật. App không dùng trợ năng (đã bỏ từ 1.36); nút nổi gọi CTS nhanh mà không cần nó.

- **Bật:** công tắc ở thẻ *Nút nổi* trên trang chính Settings (hoặc nút *Bật* trong checklist, hoặc công tắc trên đầu trang *Bong bóng*). Lần đầu app sẽ mở trang cấp quyền *Hiển thị trên ứng dụng khác* và hỏi quyền thông báo.
- **Dạng nút** (Settings → *Bong bóng* → *Dạng nút*, trước đây tên là *Kiểu*; có ô xem trước ở đầu trang; mặc định *Tia sáng* từ 1.43, trước đó là *Bong bóng*. Chỉ áp dụng khi cài mới, đặt lại cài đặt hoặc chưa từng chọn dạng nút):
  - *Bong bóng* ("quả cầu"): nút tròn đường kính 56 dp ở 100%, vẽ theo thiết kế "Halo" gồm 5 lớp: quầng xanh lavender toả quanh (thay cho bóng đen, nên không bẩn trên hình nền), vỏ trắng sữa `#F3F3FA` với bóng lavender, lõi màu nằm sâu bên trong (một đĩa tròn lùi vào 12% chứa các đốm màu, cả đĩa được làm nhoè Gaussian 0,1 lần đường kính đúng như `filter: blur()` của thiết kế, nên các màu hoà thành một đám mây tròn), lớp sương trong ở tâm và đục dần ra viền kèm ánh hồng nhạt phía trên, rồi ngôi sao bốn cánh trắng 92% có quầng sáng nhẹ. Lõi đã nhoè được tính một lần cho mỗi kích thước và màu rồi giữ lại, nên lúc rảnh không tốn gì. Android không cho cửa sổ nổi làm mờ nội dung phía sau, nên mọi lớp đều vẽ tĩnh. Khi máy ở chế độ tối, vỏ sữa chuyển thành kính tối `#1D2130` (lớp sương tối dần ra mép, ánh sáng ở đỉnh, viền và đáy dịu đi), lõi màu và ngôi sao trắng giữ nguyên nên màu rực hơn; trắng sữa thì lõi là một đám mây sữa trong vỏ tối. Thiết kế gốc để quả cầu luôn trắng sữa; dark mode này là thêm theo yêu cầu. Nút chỉ vẽ lại một lần lúc đổi giao diện.
  - **Quầng khuếch tán** đúng kích thước thiết kế (rộng gấp đôi đường kính, lệch xuống 0,18 lần đường kính, cùng bóng của vỏ sữa) nằm trong một cửa sổ nổi riêng ngay dưới nút, rộng 2,4 lần đường kính (134 dp ở 100%). Cửa sổ này không nhận chạm và giữ độ đục cửa sổ 0,8 (quầng được vẽ đậm hơn ÷0,8 để bù), nên chạm vào vùng quầng vẫn xuyên xuống app bên dưới; vùng chạm của nút vẫn chỉ là cửa sổ 76 dp. Quầng đi theo nút khi kéo, hất, bấm, mờ khi nghỉ, mờ dần khi nút hít vào dấu X, và ẩn cùng nút trước khi CTS chụp màn hình: app chỉ gọi CTS sau khi cả nút lẫn quầng đã được hệ thống xác nhận là ẩn. Đã kiểm tra trên emulator: nhấn giữ hình nền trong vùng quầng vẫn mở menu của launcher, không có log `Untrusted touch`; nhảy nút từng bước 100 px rồi chụp ngay, tâm quầng lệch tâm quả cầu không quá 6 px (nhiễu đo do vân hình nền). Nếu không thêm được cửa sổ này, nút tự vẽ quầng thu gọn vào lề 10 dp của mình như trước.
  - *Thanh mép*: thanh 12 × 56 dp (cao bằng đường kính bong bóng) dính sát mép màn hình, bo tròn phía trong, kèm bóng lavender. Màu nằm trong một vạch mảnh 4 dp chạy dọc giữa thanh, cách mỗi đầu 14 dp (dài 28 dp, nửa chiều cao thanh), bo tròn hai đầu; kính bật thì vạch nhoè nhẹ thành một đường sáng mềm, kính tắt thì vạch rõ nét. Mọi số đo co giãn theo *Kích thước*. Khi đang kéo, thanh rời mép và bo tròn cả hai đầu. Vùng chạm quanh thanh rộng 32 dp, cao 72 dp. Khi máy ở chế độ tối, vỏ thanh chuyển thành kính tối như quả cầu (viền sáng phía trong dịu đi, viền mảnh ngoài thành trắng mờ); dải màu giữ nguyên, trắng sữa thì dải là trắng sữa thật, màu quá tối như than chì được làm sáng lên một chút.
  - *Tia sáng*: ngôi sao bốn cánh của logo Gemini trên một ô vuông bo góc như icon app (trắng ở giao diện sáng, xám tối ở giao diện tối, có bóng mờ). Đường viền ngôi sao và ảnh màu của màu *Google* lấy từ file SVG logo (`res/drawable-nodpi/spark_google.jpg`); màu khác tô ngôi sao bằng màu đã chọn, chuyển từ sáng sang đậm. Kích thước, vị trí so với mép, kéo thả và nhún khi chạm giống *Bong bóng*; không có mẫu, hiệu ứng kính hay quầng sáng.
- **Độ bo góc** (Settings → *Bong bóng* → *Kiểu dáng*, thanh trượt dưới các mẫu, chỉ với *Bong bóng* và *Tia sáng*): bo góc phần nền của nút, từ 0% (vuông) tới 100% (tròn), tính theo nửa cạnh nút. *Bong bóng* mặc định 100% (tròn như trước), áp dụng cho cả 3 mẫu (vỏ, lớp sương, viền, vòng ngoài của Kiểu 2 và đĩa của Kiểu 3; vòng màu và lòng đĩa bên trong vẫn tròn). *Tia sáng* có giá trị riêng, mặc định 55% (ô vuông bo góc như icon app). Quầng sáng và bóng giữ hình tròn.
- **Mẫu bong bóng** (chỉ dạng bong bóng, Settings → *Bong bóng* → *Mẫu bong bóng*, mặc định Kiểu 1): một hàng 4 ô, mỗi ô vẽ đúng bong bóng đó với màu đang chọn, tên kiểu hiện ở góc phải tiêu đề. Mọi kiểu đều nằm gọn trong đường kính nút (cửa sổ nút chỉ có thêm lề 10 dp cho quầng), dùng chung quầng sáng và bóng đổ, chỉ vẽ lại khi đổi cài đặt.
  - *Kiểu 1 · Quả cầu*: quả cầu sữa có lõi màu nhoè như mô tả ở trên (bản gốc).
  - *Kiểu 2 · Giọt nước*: viền kính sữa dày (ám nhẹ màu nút) ôm một đĩa màu nhạt, trong đó một dải chất lỏng màu đậm cuộn vào từ góc trên phải kèm một dải sáng hơn dọc mép; ánh sáng bắt ở góc trên trái của viền, một ngôi sao nhỏ nổi trên dải màu.
  - *Kiểu 3 · Vòng sáng*: vỏ sữa (kính tối ở chế độ tối) với một vòng màu toả sáng nhẹ, chạy vòng qua 4 màu Google hoặc bộ Ngẫu nhiên, hoặc các sắc sáng-đậm của một màu; ngôi sao ở giữa mang màu như bong bóng trơn. Với trắng sữa trên nền sáng, vòng là màu bạc ánh tím để còn thấy.
  - *Kiểu 4 · Viên ngọc*: cả bong bóng là một khối cầu bóng của chính màu đó (sáng ở trên trái, đậm dần về dưới phải), có điểm sáng mềm, ánh sáng hắt ở đáy viền và ngôi sao trắng ở giữa; trắng sữa thành viên ngọc trai với ngôi sao tối. Tự mang màu nên giống nhau ở cả hai chế độ.
  - Mọi kiểu đều luôn dùng màu chuyển. *Hiệu ứng kính* chỉ áp dụng cho Kiểu 1, nên công tắc này ẩn khi chọn Kiểu 2–4.
- **Mẫu thanh mép** (chỉ dạng thanh mép, cùng chỗ với *Mẫu bong bóng*, mặc định Kiểu 1): 4 ô vẽ thanh đứng tự do với màu đang chọn. Mọi kiểu nằm gọn trong vùng chạm 32 × 72 dp của thanh; khi kéo, thanh rời mép và bo tròn cả hai đầu như trước.
  - *Kiểu 1 · Thanh kính*: thanh sương với vạch màu ở giữa như mô tả ở trên (bản gốc).
  - *Kiểu 2 · Vạch sáng*: không có nền, chỉ một vạch màu bo tròn 4,5 × 36 dp cách mép 4 dp, toả sáng nhẹ bằng chính màu của nó. Trắng sữa là vạch bạc trên nền sáng, sữa thật trên nền tối.
  - *Kiểu 3 · Viên màu*: cả thanh 12 × 56 dp tô màu chạy dọc từ trên xuống (4 màu Google, bộ Ngẫu nhiên, hoặc sáng sang đậm của một màu), bóng sáng phía mép bo tròn, bóng đổ theo màu nút, ngôi sao trắng ở giữa. Trắng sữa là thanh ngọc trai với ngôi sao tối.
  - *Kiểu 4 · Nửa ngọc*: nửa viên ngọc 18 × 40 dp nhô ra từ mép thành hình chữ D, cùng chất liệu với *Viên ngọc* của bong bóng (khối cầu bóng, điểm sáng mềm, ngôi sao trắng); khi kéo là một viên ngọc bo tròn trọn vẹn.
  - *Hiệu ứng kính* chỉ áp dụng cho Kiểu 1 của thanh mép, nên cũng ẩn khi chọn Kiểu 2–4.
- **Hiệu ứng kính** (cả hai kiểu, mặc định bật): chọn chất liệu của nút, dùng chung cho bong bóng và thanh mép nên hai kiểu luôn đồng bộ. Trong code đây là một biến duy nhất (`material` của `BubblePainter`), có 4 giá trị: kính hoặc trơn, giao diện sáng hoặc tối. Mỗi giá trị gồm màu vỏ, viền sáng phía trong và viền mảnh phía ngoài.
  - Màu vỏ của mọi kiểu là trắng sữa `#F3F3FA` khi máy ở chế độ sáng, kính tối `#1D2130` khi ở chế độ tối (đo trên emulator: nền bong bóng trơn và vỏ thanh mép ra đúng cùng một màu ở cả hai chế độ). Nút chỉ vẽ lại một lần lúc đổi giao diện, không theo dõi gì thêm, nên không tốn pin.
  - Bật (kính): bong bóng là quả cầu như mô tả ở trên; thanh mép là thanh sương với vạch màu nhoè nhẹ, có viền sáng phía trong.
  - Tắt (trơn): bong bóng thành hình tròn nền trơn, màu chuyển vào ngôi sao ở giữa (vẫn có quầng hoặc bóng nhẹ); thanh mép thành thanh nền trơn với vạch màu rõ nét, không viền sáng. Nếu đang bật *Màu chuyển* thì ngôi sao tô dải màu chuyển (màu thường: sáng sang đậm theo đường chéo; *Google*: 4 màu logo chuyển vòng quanh tâm; *Ngẫu nhiên*: 4 sắc của bộ chéo góc), tắt thì là một màu trơn (màu *Google*: 4 mảng màu tách bạch như logo). Với trắng sữa trên nền sáng, ngôi sao chuyển sang màu tối để vẫn thấy; trên nền tối, màu quá tối như than chì được làm sáng lên một chút.
- **Quầng sáng** (chỉ kiểu bong bóng, mặc định bật): quầng và bóng đổ lấy theo màu nút (màu đơn: chính màu đó, bóng là sắc đậm hơn 25%; *Google*: xanh Google; *Ngẫu nhiên*: màu đậm nhất của bộ; màu sáng như trắng sữa giữ lavender của thiết kế vì quầng trắng sẽ chìm trên nền sáng). Tắt thì bỏ quầng và cửa sổ quầng, chỉ còn bóng đổ nhẹ trong lề 10 dp của nút để quả cầu vẫn nổi trên nền trắng.
- **Vị trí so với mép** (chỉ kiểu bong bóng, -50% đến 50%, mặc định 0%; trước đây tên là *Ẩn vào mép*): dịch bong bóng theo phần trăm đường kính, như nhau cho mép trái và mép phải. 0% là sát mép. Số dương đẩy dần ra ngoài mép để nút chiếm ít chỗ hơn: 50% là khuất đúng một nửa, phần còn lộ ra vẫn bấm được. Số âm kéo dần vào trong màn hình (thấy cả quầng phía mép): -50% là cách mép nửa bong bóng. Cách tính: lượng cửa sổ nằm ngoài mép = lề quầng + phần trăm × đường kính (âm thì cửa sổ lùi vào trong). Giá trị cũ ngoài khoảng (bản trước cho tới 60%) tự kẹp về 50%. Đo trên emulator (kích thước 100%, đường kính 56 dp, khung cửa sổ 200 px, màn hình 1080 px): 0% ở mép phải → `[906…1106]`, tức cửa sổ lấn ra ngoài đúng phần lề 10 dp. Ô xem trước vẽ bong bóng ở mép phải, kèm phần trăm ngay dưới.
- **Vị trí dọc** (cả hai kiểu, 0–100%, mặc định 35%): chiều cao của nút trên màn hình, 0% là ngay dưới thanh trạng thái, 100% là dưới cùng. Nút luôn nằm giữa thanh trạng thái và thanh điều hướng (thanh 3 nút hoặc vạch vuốt Home), không bao giờ đè lên hai thanh này, kể cả khi kéo hay hất mạnh, giống bong bóng chat Messenger. Chiều cao hai thanh (tính cả tai thỏ) lấy theo hệ thống, như khi thanh đang hiện. 100% là ngay trên thanh điều hướng. Kéo thanh trượt thì nút chạy theo ngay. Kéo nút bằng tay hoặc bấm *Đặt lại vị trí nút* trong lúc đang mở trang cài đặt thì thanh trượt cũng tự cập nhật theo.
- **Màu nút:** mặc định là *Google* (4 màu logo chính thức: xanh `#4285F4`, đỏ `#EA4335`, vàng `#FBBC05`, xanh lá `#34A853`). Thứ tự trong bảng màu: *Theo hình nền* đứng đầu (ô chữ A, Android 12+: màu nhấn Material You, tự đổi khi đổi hình nền hoặc theme), rồi *Google*, xanh dương, tím, hồng, cam, xanh lá, xanh ngọc, than chì, trắng sữa, và cuối cùng là *Ngẫu nhiên* (ô có icon xáo trộn): mỗi lần chạm, app tạo một bộ 4 màu mới hài hoà (một sắc chủ đạo ngẫu nhiên và ba sắc lân cận, tươi sáng kiểu pastel; màu đậm nhất luôn đủ đậm để ngôi sao trắng và viền vẫn nổi) và chọn luôn bộ đó. Màu *Cực quang* (4 sắc ngọc `#7ED6E4`, xanh tím `#8C98F4`, hồng tím `#EE7BE6`, hồng `#F59AAE` của thiết kế gốc) có tới bản 1.24 và là mặc định cũ; từ 1.25 bỏ khỏi bảng màu, máy đang lưu màu này sẽ chuyển sang *Google*; bộ màu đó chỉ còn là bộ *Ngẫu nhiên* trước lần xáo đầu tiên. Bộ màu được lưu lại cho tới lần chạm sau. Bộ ngẫu nhiên vẽ như màu Google: 4 đốm hoà trong lõi quả cầu, vạch 4 màu ở thanh mép, ngôi sao 4 màu ở bong bóng trơn; tắt *Màu chuyển* thì thành 4 mảng tách bạch. Màu nằm trong lõi, mép quả cầu luôn trắng sữa; ô chọn màu là một quả cầu thu nhỏ. Với màu trắng sữa, ngôi sao tự chuyển sang màu tối để vẫn nhìn rõ. Màu đã lưu từ bản cũ (ví dụ xanh Google `#1A73E8`) vẫn được vẽ như cũ, chỉ không có ô nào được chọn.
- **Màu chuyển** luôn bật, áp dụng cho mọi màu (từ 1.40 không còn công tắc; trước đó là công tắc *Màu chuyển*, cũ hơn nữa là *Màu gradient*; giá trị đã lưu bị bỏ qua):
  - *Thanh mép*: bật thì dải màu chuyển từ trên xuống, từ sắc sáng sang sắc đậm của chính màu đó; màu *Google* chuyển qua 4 màu logo. Tắt thì màu phẳng; màu *Google* thành 4 dải tách bạch (đỏ, vàng, xanh lá, xanh).
  - *Bong bóng*: bật thì lõi là một đốm sáng hơn lệch trái hoà vào một đốm đậm hơn phía dưới-phải; tắt thì là một đốm đều ở giữa. *Google* luôn là 4 đốm màu hoà vào nhau.
  - Ô xem trước dùng đúng đoạn mã vẽ của nút thật, nên luôn giống hệt nút sẽ hiện.
- **Dùng:**
  - Chạm để mở CTS. Khi ngón tay chạm, nút sáng lại 100% trong 120 ms và quả cầu bóp dẹt 0,9 × 0,86 rồi nảy lại như giọt nước.
  - Giữ để mở Settings. Hoặc chọn *Giữ nút nổi → Gemini* (Settings → *Bong bóng* → *Hành vi*) để giữ nút mở **bảng Gemini** ("Ask Gemini", có chip *Ask about screen* và nút *Live*) đúng như giữ nút nguồn. App gọi cùng binder `showSessionFromSession` như khi mở CTS nhưng **không** gửi `omni.entry_point` (chính khoá này mới làm Google mở CTS), nên hệ thống mở phiên của trợ lý mặc định; cách này lấy từ bản *VISTrigger* của MiCTS. Vì gọi từ tiến trình đang ấm nên nhanh như một lần chạm. Trước khi gọi, app kiểm tra: Android 10 trở lên, đã cài và bật app Gemini (`com.google.android.apps.bard`), đã cài và bật Google app (Gemini chạy trong Google app), Google là trợ lý mặc định. Thiếu gì thì hiện toast nói rõ thiếu gì và mở thẳng trang *Bong bóng*, nơi có chip trạng thái và nút sửa tương ứng (*Cài Gemini* mở CH Play, *Bật* mở chi tiết app, *Chọn trợ lý* mở trang chọn trợ lý mặc định). App không đọc được trợ lý bên trong Google app là Gemini hay Google Assistant cũ; nếu bảng hiện ra là Assistant cũ thì mở app Gemini và chuyển sang Gemini. Nút không ẩn khi gọi Gemini (bảng chỉ chụp màn hình khi bạn chạm *Ask about screen*). Khi giữ nút đã là Gemini, mở Settings bằng thông báo của nút nổi, giữ icon app hoặc giữ tile.
  - **Menu nhanh** (từ 1.44; Settings → *Bong bóng* → *Thao tác* → *Chạm nút nổi* → *Menu nhanh*, mặc định là *Một thao tác*): chạm nút thì nút thành đĩa X và các thao tác (Circle to Search, Dịch câu, Gemini, Cài đặt) bung ra thành các ô icon trên một vòng cung quanh nút, như AssistiveTouch. Chạm một ô để chạy thao tác đó; chạm ra ngoài, chạm X hoặc bấm Back để đóng. Vòng cung mở về phía giữa màn hình và tự xoay hoặc khít lại cho vừa giữa thanh trạng thái và thanh điều hướng. Chọn mục nào hiện (ít nhất một), kéo tay nắm ⠿ để đổi thứ tự (mục trên cùng nằm đầu vòng cung), chỉnh *Cỡ ô* từ 75% đến 120% (cùng thang với *Kích thước* bong bóng: 100% là 56 dp, nên cùng con số là cùng cỡ; riêng với cỡ nút nổi để nút nhỏ cho đỡ vướng mà ô vẫn đủ to để chạm; từ 1.47, trước đó 80–130% của 52 dp, giá trị cũ được quy đổi) và *Khoảng cách tới nút* từ 70% đến 100%. Khoảng cách tính theo cỡ ô (ô to thì vòng cung rộng ra theo), nên 70% luôn là mức sát nhất mà các ô chưa đè lên nhau. Trước khi gọi CTS, menu biến mất hẳn khỏi màn hình nên không lọt vào ảnh chụp. Chạm đúp và giữ vẫn làm thao tác riêng của chúng (mục *Cử chỉ khác*); có chạm đúp thì menu mở chậm khoảng 0,3 giây.
  - Kéo để di chuyển (nút nhấc lên, to 1,08 lần); khi thả, nút lướt vào mép theo kiểu lò xo (nảy nhẹ, giống bong bóng chat Messenger) chứ không nhảy thẳng vào. Hất sang trái/phải thì nút bay về mép phía đó; hất lên/xuống thì nút trôi thêm theo đà rồi mới dừng. Thả chậm thì nút về mép gần nhất.
  - *Độ đậm khi nghỉ*: 2 giây sau lần chạm cuối, nút mờ dần về độ đậm đã chọn (một hiệu ứng ngắn 0,3 s, không có timer nào chạy khi rảnh).
  - Kéo xuống để tắt, giống bong bóng chat Messenger: khi bắt đầu kéo, dấu X hiện ở cuối màn hình: vòng tròn tối 56 dp có viền sáng, kèm nhãn "Kéo vào đây để tắt". Kéo tâm nút vào trong bán kính 96 dp quanh X thì nút tự hít vào (rung nhẹ, vòng X to lên 76 dp, chuyển đỏ `#C4302B` với một vòng đỏ nhạt 8 dp bao quanh, nhãn đổi thành "Thả để tắt nút nổi"; nút nằm gọn trong vòng, đường kính 56 dp dù đặt kích thước nào); thả tay lúc đó là nút nổi tắt hẳn, như bấm *Tắt* trên thông báo. Kéo ra xa hơn 128 dp thì nút rời X. Thiết kế có một lớp tối phủ dải dưới màn hình, nhưng cửa sổ phủ cả chiều ngang từng làm việc kéo bị giật, nên nhãn nằm trên một viên thuốc tối nhỏ riêng để vẫn đọc được trên mọi nền; cửa sổ của X chỉ vừa vòng tròn và nhãn (khoảng 168 × 128 dp, to thêm nếu đặt cỡ chữ lớn). Android giới hạn độ đục của cửa sổ này ở 80% (để chạm vẫn xuyên xuống app bên dưới), nên màu đỏ trông nhạt hơn một chút. Không cần kéo tới tận nơi: hất mạnh nút xuống *nhắm thẳng* vào X (như bong bóng hội thoại của Android) thì nút tự bay vào X rồi tắt. Phải hất đủ nhanh (từ 2.000 dp/giây) và đường bay phải đi qua sát X (lệch tối đa 48 dp), nên kéo nhanh hay hất chéo lệch hướng thì nút chỉ lướt về mép như thường. Áp dụng cho cả *Thanh mép* lẫn *Bong bóng*. Vị trí đã lưu không đổi, nên bật lại nút sẽ hiện đúng chỗ cũ. Không muốn thì tắt công tắc *Kéo xuống dấu X để tắt* (Settings → *Bong bóng* → *Hành vi*, mặc định bật): khi đó kéo chỉ để di chuyển nút, không hiện dấu X.
- **Tắt khi không dùng (đỡ pin):**
  - kéo nút xuống dấu X ở cuối màn hình (xem trên; nếu công tắc *Kéo xuống dấu X để tắt* đang bật);
  - nút *Tắt* trên thông báo;
  - ô *Nút nổi CTS* trong Quick Settings / Trung tâm điều khiển: bấm để bật hoặc tắt. Khi bật, app thử khởi động nút ngay tại chỗ (bảng điều khiển vẫn mở); chỉ khi hệ thống không cho thì mới qua một màn hình ẩn (bảng điều khiển sẽ thu lại).
    - Thêm ô nhanh: Settings → *Trung tâm điều khiển*, có 4 ô: *Circle to Search*, *Dịch câu*, *Gemini*, *Nút nổi CTS*. Nút này dùng `StatusBarManager.requestAddTileService` (Android 13+); hệ thống hiện hộp thoại "Thêm ô?" và bạn chỉ cần đồng ý.
    - Nếu ROM không hỗ trợ hộp thoại này: mở Trung tâm điều khiển → biểu tượng bút (chỉnh sửa) → tìm ô *Nút nổi CTS* (hoặc *Circle to Search*) rồi kéo lên. Trên OriginOS, ô của app bên thứ ba có thể nằm ở cuối danh sách; nếu không thấy, hãy mở app một lần hoặc khởi động lại máy.
  - giữ icon app → *Bật/tắt nút nổi*;
  - công tắc trong Settings.
- **Pin:** khi bật, app chạy một foreground service nhưng không có timer, không quét, không giữ wakelock; nó chỉ giữ app trong bộ nhớ. Android bắt buộc service này phải có một thông báo thường trực. Tắt nút là giải phóng hoàn toàn.
  - Đo bằng `scripts/idlecost.sh` trên emulator (bản 1.4, nút đang bật, rảnh 120 s): 0 ms CPU, 0 khung hình vẽ lại, 0 wakelock, 0 alarm, 0 job; RAM khoảng 17.6 MB.
  - Sau khi mở màn hình Settings, RAM lên khoảng 28 MB. Phần tăng thêm chủ yếu là mã chương trình được map từ file (hệ thống có thể thu hồi bất cứ lúc nào) và cache vẽ giao diện; Java heap chỉ khoảng 2 MB.
  - Chi phí còn lại là các lớp hiển thị tĩnh mà hệ thống phải ghép lên màn hình: cửa sổ nút, và ở kiểu bong bóng có *Quầng sáng* thì thêm cửa sổ quầng (vẽ một lần, không vẽ lại khi rảnh). Tắt *Quầng sáng* là bỏ được cửa sổ thứ hai.
  - **Lúc tương tác** (bản 1.22): nút chỉ vẽ lại khi hình vẽ thật sự đổi. Trước đây mỗi lần dời cửa sổ (từng điểm chạm khi kéo, từng khung hình khi nút trượt về mép, từng nấc thanh trượt *Vị trí dọc*) Android đều ghi lại toàn bộ hình quả cầu (bitmap lõi, các lớp gradient, hiệu ứng nhoè), vì `updateViewLayout` gọi `requestLayout()` trên view gốc và hàm đó luôn đánh dấu view phải vẽ lại. Giờ nút nằm trong một khung rỗng làm gốc cửa sổ nên giữ được hình vẽ, mọi setter của nút bỏ qua giá trị không đổi, và trong lúc kéo + trượt nút được giữ trong một hardware layer (như dấu X). Đo trên emulator bằng log tạm: kéo thanh trượt *Vị trí dọc* từ 30% tới 70% → 0 lần vẽ lại (trước: một lần mỗi điểm chạm); một lần kéo-thả → 2 lần vẽ lại (vào và ra layer; trước: mỗi khung hình). Ngoài ra mỗi lần xếp lại nút chỉ hỏi WindowManager một lần (trước 3 lần), và các thay đổi cài đặt dồn về một lần nạp lại mỗi khung hình, bỏ qua nếu cài đặt không đổi.
- **Ẩn khỏi ảnh chụp:** mặc định, khi bấm nút app vẽ một khung hình trống. Nó dùng `AttachedSurfaceControl.applyTransactionOnDraw` kèm `addTransactionCommittedListener` (API 33+), và chỉ gọi CTS sau khi SurfaceFlinger xác nhận khung hình đó đã được áp dụng. Thường mất khoảng 1–2 khung hình; nếu sau 200 ms vẫn chưa có xác nhận thì vẫn gọi. Bản 1.2 chỉ chờ cố định 2 khung hình sau khi đặt window alpha = 0, và trên emulator CTS vẫn chụp dính nút; bản 1.3 đã kiểm chứng ảnh CTS chụp không còn nút. Sau thời gian *Hiện lại nút sau khi bấm* (mặc định 3 s), nút mới hiện lại. Nếu lúc đó CTS vẫn đang mở, nút sẽ nằm đè lên giao diện CTS; tăng thời gian này, hoặc bật *Hiện lại nút khi CTS đóng*.
  - **Hiện lại nút khi CTS đóng** (mặc định bật, nhưng chỉ có tác dụng khi đã cấp quyền bên dưới): nút ẩn suốt lúc CTS mở và hiện lại ngay khi CTS đóng. CTS chạy như một activity của Google app (`LensientActivity`, mở qua `GoogleAppGatewayActivity`). App đọc sự kiện activity của hệ thống (`UsageStatsManager.queryEvents`) để thấy activity đó được mở rồi bị đóng, nên cần quyền *Truy cập dữ liệu sử dụng* (Usage access) do bạn tự cấp trong Cài đặt. Không có API báo sự kiện này cho app thường, nên app kiểm tra 4 lần/giây, nhưng chỉ trong lúc nút đang ẩn; khi rảnh vẫn không có timer nào. Nếu sau 8 s không thấy CTS mở (gọi lỗi, ROM khác), hoặc CTS mở quá 10 phút, nút vẫn hiện lại. Khi chưa có quyền, app dùng thời gian cố định như cũ.
    - Đã kiểm thử trên emulator API 37: CTS mở 7 s rồi đóng bằng Back (nút ẩn suốt, hiện lại ngay khi hiệu ứng đóng của CTS kết thúc); CTS mở trên chính Google app; bấm một kết quả mở sang Chrome (nút hiện lại khi Chrome lên). Thu hồi quyền thì quay về thời gian cố định.
    - Nếu từ CTS bạn mở một trang ngay trong Google app, app coi như CTS vẫn mở và nút chờ tới khi bạn rời Google app.
    - Không dùng thanh trạng thái/điều hướng để nhận biết được, vì chúng vẫn hiện khi CTS mở.
  - Nếu gọi CTS thất bại, nút hiện lại ngay (không chờ).
- **Ẩn thông báo hiển thị trên ứng dụng khác** (*Hành vi*, mặc định tắt): thông báo này do Android đăng, không vuốt bỏ được và kênh của nó cũng không tắt được. `OverlayNoticeHider` (`NotificationListenerService`, cần quyền *truy cập thông báo*) hoãn đúng thông báo đó, mỗi lần 1 ngày (Android không cho huỷ hoãn, nên tắt tuỳ chọn thì tối đa 1 ngày sau thông báo mới hiện lại). Manifest loại các nhóm tin nhắn, cảnh báo và đang diễn ra (Android 12+), và listener chỉ được bind khi cả tuỳ chọn lẫn nút nổi đang bật. Android 13+ có thể đòi *Cho phép chế độ cài đặt bị hạn chế* trong Thông tin app vì app không cài từ cửa hàng.
- **Tự bật lại** sau khi khởi động lại máy hoặc cập nhật app, nếu lần trước bạn để nút bật. Trên OriginOS cần bật *Tự khởi động* cho CTS Fast thì tính năng này mới chạy.
  - Nếu hệ thống buộc dừng app (force-stop, OriginOS dọn dẹp), nút sẽ tự bật lại vào lần tới bạn mở CTS bằng icon hoặc tile, hoặc mở Settings. Lúc đó app đang ở foreground nên Android cho phép khởi động lại service.
  - Từ Android 15, hệ thống gửi lại `BOOT_COMPLETED` khi app vừa bị buộc dừng được mở lại. App cũng thử bật lại nút từ tín hiệu này, nhưng đôi khi Android không cho; app chỉ ghi một dòng cảnh báo rồi chờ lần mở tiếp theo.
- **Với app ngân hàng:** đa số chỉ tự ẩn nút nổi khi bạn đang ở trong app của họ, không chặn hẳn. Bạn nên kiểm tra lại với app ngân hàng mình dùng.

## Đo độ trễ

### Phía app (log `CTSFast` và mục "Lịch sử gọi CTS")

Mỗi lần trigger, app ghi một dòng log:

```
CTSFast: source=APP cold=true procStart=… procStartRequested=… appOnCreate=… proc->t0=85ms requested->t0=140ms
         t0=… t1=… t2=… t1-t0=12ms (delay=0 resolve=9) t2-t1=6ms ok=true sig=showSessionFromSession(IBinder,Bundle,int,String)
```

- `t0`: lúc entry point bắt đầu chạy (`Activity.onCreate`, callback của tile/nút nổi, hoặc nút Test).
- `proc->t0` / `requested->t0` (chỉ có khi cold start): thời gian từ lúc process được fork (hoặc được yêu cầu khởi động, API 33+) đến `t0`. Đây là chi phí cold start của chính app.
- `t1 − t0`: thời gian từ `t0` đến ngay trước khi gọi binder. Gồm đọc cấu hình, `delay` cấu hình và `resolve` (chỉ ở lần đầu trong process).
- `t2 − t1`: thời gian gọi binder vào system_server.
- Mỗi lần resolve (một lần cho mỗi process) có thêm một dòng `resolved showSessionFromSession(...) via ... (getService=… asInterface=… methodLookup=…)`. Dòng này liệt kê mọi chữ ký có trên ROM và chi tiết thời gian của từng bước resolve.
- `cold`: process được tạo ra cho chính lần trigger này. Ngược lại là `warm` (process đã sống trước đó, ví dụ vì nút nổi hoặc tile).

Settings → *Lịch sử gọi CTS* hiển thị 20 lần gần nhất với nguồn, cold/warm, `t1−t0`, `t2−t1` và trạng thái thành công/thất bại.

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

Trang *Trợ lý & Google app* trong Settings cho biết phiên bản Google app, Google có bị buộc dừng (force-stop) không và có bị tối ưu pin không, kèm nút mở đúng chỗ để sửa.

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
| Nút nổi (ẩn khỏi ảnh chụp) | 19–25 ms (gồm ~2 khung hình chờ ẩn) | 3–14 ms | nhanh đều ở mọi lần bấm, không mở activity |
| Thất bại (không có VIS) | — | 1 ms | `ok=false`, có Toast, không crash |

Số liệu emulator dao động nhiều, chỉ dùng để so sánh tương đối.

- Vài lần gọi đầu, ngay sau khi emulator khởi động, Google log `Omni invocation failed: not enabled`. Ở lần gọi đầu tiên đó (Google cold), từ `t2` đến khi Google log `Trying to handover invocation into Omni` mất khoảng 3 giây, nghĩa là phần chậm nằm ở phía Google.
- Các lần gọi sau đó (lúc đó bằng nút trợ năng, nay đã bỏ), Google đã mở activity omnient/Lens (`…omnient.host.invocation.lensient.VisProcessSplitEntrypoint`). Lỗi `not enabled` vì vậy có thể chỉ là tạm thời, trong lúc Google đồng bộ cấu hình sau khi vừa khởi động hoặc vừa cập nhật.

**Chưa kiểm thử trên vivo X200 Pro mini/OriginOS:** hành vi kill/freeze của OriginOS, độ rung, và việc OriginOS có cho đọc `Settings.Secure` hay không.

## Settings

Màn hình Settings dùng hệ thiết kế "Halo": nền xám lạnh `#F3F4F7`, thẻ trắng bo góc 22, chữ đậm và một màu nhấn chàm `#2F45D1`, để quả cầu của nút nổi là thứ duy nhất có màu. Font là Be Vietnam Pro (đóng gói sẵn trong app, giấy phép SIL OFL 1.1, xem `licenses/OFL-BeVietnamPro.txt`). Thiết kế gốc chỉ có giao diện sáng; giao diện tối dùng bảng màu suy ra từ đó (cùng vai trò, chữ vẫn đạt tương phản 4.5:1), quả cầu giữ nguyên.

Trang chính, từ trên xuống: thẻ *Nút nổi* (quả cầu đúng màu đang chọn, mờ đi khi tắt; chip trạng thái; công tắc bật/tắt; nút *Thử mở CTS* và *Tuỳ chỉnh*), checklist *Sẵn sàng* với số mục đạt (ví dụ 3/4; mục nút nổi có nút *Bật* ngay tại chỗ), nhóm *Cấu hình*, nhóm *Khác*, và phiên bản app ở cuối. Mỗi mục có ô icon, tên được tự xuống dòng, một dòng trạng thái và mũi tên ›. Bấm vào một mục sẽ mở trang con; nút ← hoặc phím Back đưa về trang chính. Nút ? ở góc trên mở *Hướng dẫn*.

| Mục | Nội dung |
|---|---|
| **Bong bóng** | Công tắc bật/tắt trên đầu trang; xem trước; dạng nút (bong bóng / thanh mép); mẫu bong bóng hoặc mẫu thanh mép (Kiểu 1–4); màu, màu chuyển, hiệu ứng kính, quầng sáng; kích thước, vị trí so với mép, độ đậm khi nghỉ, vị trí dọc, đặt lại vị trí; hành vi (quyền hiển thị nếu chưa cấp, ẩn khỏi ảnh chụp, hiện lại khi CTS đóng hoặc sau thời gian cố định, kéo xuống X để tắt, tự bật sau khi khởi động, thêm ô vào Trung tâm điều khiển, giữ nút nổi mở cài đặt hay bảng Gemini kèm kiểm tra Gemini đã sẵn sàng); mẹo giữ nút sống trên OriginOS |
| **Trợ lý & Google app** | Trợ lý mặc định, tình trạng Google app, các nút mở cài đặt tương ứng |
| **Khi gọi CTS** | Rung, delay khi mở app, delay của tile |
| **Trung tâm điều khiển** | Thêm các ô Quick Settings; chỉ ghi *Đã thêm* khi hệ thống thật sự gọi tới ô (`AppTileService`). Android 15+: nút *Gỡ* tắt service của ô nên ô rời khỏi bảng, *Thêm* bật lại |
| **Lịch sử gọi CTS** | 20 lần gọi gần nhất |
| **Hướng dẫn** | Các cách gọi CTS, cách mở Settings, cách đo độ trễ |
| **Nâng cao** | Attribution tag, flags, khôi phục mặc định |

Giữ nút nổi (khi chưa đổi thành Gemini) hoặc chạm vào thông báo của nút nổi sẽ mở thẳng trang *Bong bóng*.

Các tuỳ chọn:

- Thời gian chờ khi gọi bằng app hoặc cử chỉ (mặc định 0 ms) và khi gọi bằng ô (mặc định 300 ms), mỗi delay chỉnh được từ 0 đến 800 ms.
- Rung nhẹ khi thành công (`EFFECT_CLICK`), **mặc định tắt**.
- Attribution tag (mặc định `hyperOS_home`, để trống nghĩa là `null`) và flags (mặc định 7).
- Nút *Thử mở CTS* (trước đây là *Test trigger*).
- **Icon app** (*Giao diện* → *Icon app*): 30 màu, mặc định *Trắng đen*. Mỗi icon là một `activity-alias` của `TriggerActivity` trong manifest, chỉ một alias được bật; `AppIcon.apply` đổi alias bằng `PackageManager` với `DONT_KILL_APP` nên nút nổi không bị tắt. Hệ thống tự nhớ alias đang bật, cập nhật app không mất lựa chọn. *Đặt lại cài đặt* đưa icon về *Trắng đen*. Đổi icon mặc định ở bản sau thì `dropUnpickedDefault` (chạy sau khi cập nhật) tắt icon mặc định mới nếu người dùng đã chọn icon khác, để không hiện hai icon.
- Các cách mở Settings: giữ icon → *Cài đặt* (app shortcut), giữ tile, hoặc chạm thông báo của nút nổi.

## Giấy phép

GPL-3.0-or-later. Cơ chế gọi CTS được tham khảo từ MiCTS © parallelcc, GPL-3.0.

Font Be Vietnam Pro © 2021 The Be Vietnam Pro Project Authors, SIL Open Font License 1.1 (`licenses/OFL-BeVietnamPro.txt`).
