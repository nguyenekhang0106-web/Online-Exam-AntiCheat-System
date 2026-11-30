# 7D.4 — Nghiệm thu webcam, 30/11/2026

## Tải backend

Maven Wrapper chạy offline, Tomcat và MySQL test cô lập. Kịch bản 7F.4 dùng tài khoản đăng nhập qua HTTP, gửi sự kiện NO_FACE mô phỏng rồi tải JPEG hợp lệ. Mỗi sinh viên trong kịch bản có đúng một bản ghi ảnh. Đây là tải backend, số sinh viên không đại diện cho số trình duyệt chạy AI đồng thời.

| Sinh viên / Dashboard | Request/s | Event p50/p95/p99 (ms) | Upload p50/p95/p99 (ms) | Participants p95 (ms) | E2E p95 (ms) |
|---|---:|---|---|---:|---:|
| 30 / 1 | 43,8 | 339/413/496 | 590/1166/1228 | 695 | 1976 |
| 50 / 3 | 116,0 | 59/201/227 | 418/702/768 | 434 | 1487 |
| 100 / 5 nhiều đề | 131,6 | 412/623/667 | 724/1383/1463 | 434 | 1486 |
| 100 / 5 cùng đề | 118,3 | 306/1156/1206 | 618/1289/1448 | 1466 | 2329 |

**FAIL mục tiêu độ trễ.** Với 100 sinh viên cùng đề, autosave p95 2302 ms, heartbeat 1268 ms, chuyển thông báo WS 193 ms. Có 21 lượt chờ khóa dòng, 41 kết nối MySQL tối đa, 0 kết nối bị hủy. Gửi 4.671.600 byte JPEG, metadata sau xử lý ghi nhận 4.361.800 byte. Đây là lượng dữ liệu ứng dụng, chưa đo IOPS thiết bị. Mẫu này bao gồm ghi ảnh, khác tải 7D.3B. Chưa tách được phần độ trễ do mã hóa, đĩa, khóa và truy vấn.

**PASS tính toàn vẹn theo kiểm tra của runner.** Cả bốn mức tải có 0 lỗi mạng, 0 HTTP 5xx và 0 HTTP 429. Đã đối chiếu số lượt, số ảnh, chấm điểm và cảnh báo trùng. HTTPS/WSS dùng chứng thư thử nghiệm cục bộ. Runner kiểm tra quyền, CSRF, phạm vi đề, rollback và thu hồi WebSocket khi logout. Log có percentile từng endpoint, mã HTTP, đóng/mở WS và tài nguyên theo từng mức tải tại `.local/validation-7d4/load.log`.

## Edge và MediaPipe

**PASS trên Edge thật với thiết bị giả lập.** Ảnh mẫu qua canvas → video → AI Worker → ngưỡng liên tục → Event API. MySQL chứa cả NO_FACE và MULTIPLE_FACES. Bộ kiểm tra kiểm đếm sự kiện trên Dashboard qua WebSocket và kiểm tra ảnh trong phạm vi được phép. Đã đối chiếu trên cùng lượt thi với WS, Dashboard REST và liên kết ảnh trong review (webcam-release.log). Ảnh vẫn bị từ chối đọc sau khi hết hạn dù lần xóa file trên đĩa thất bại.

| Khung thử | Trống | Một mặt | Hai mặt | Tối | Che một phần | Xoay 30° | Xoay 60° | Nền trích từ ảnh |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Số mặt thực tế detector trả về | 0 | 1 | 2 | 1 | 1 | 1 | 1 | 0 |

Ảnh tối, che và xoay được tạo từ cùng một ảnh gốc. Hai khung âm tính cho kết quả 0; mẫu nhỏ này chưa đủ ước lượng tỷ lệ false positive. Xoay trong mặt phẳng chưa kiểm tra được khuôn mặt nhìn nghiêng.

| Phép đo trên cùng Edge, giữ preview | AI chạy | AI dừng |
|---|---:|---:|
| CPU, % của một lõi | 23,2 | 11,5 |
| Tổng bộ nhớ private của Edge (MiB) | 543,4 | 552,3 |
| Tốc độ suy luận quan sát (FPS) | 3,30 | 0 |
| Autosave một lần (ms) | 47 | 34 |
| Heartbeat một lần (ms) | 18 | 15 |

Suy luận trung bình 16,45 ms trên 36 mẫu. CPU đo trong cửa sổ khoảng 3 giây; RAM là số đo tức thời. Chưa đủ số lần lặp để kết luận về tiêu thụ bộ nhớ, pin hay độ trễ tương tác của máy sinh viên. **PASS** giải phóng camera khi sang trang xác nhận nộp và khi heartbeat nhận ra phiên vừa logout ở một yêu cầu khác. Ca bổ sung đã PASS cả hết giờ thật và buộc nộp từ server sau sự kiện thoát toàn màn hình gửi qua API test. Đã kiểm tra track ended, worker dừng và trạng thái AUTO_SUBMITTED/FORCED_SUBMITTED trong MySQL. Runner ghi nhận cả trường hợp giải phóng khi trình duyệt điều hướng. Chưa quan sát đèn camera vật lý trong bất kỳ trường hợp nào.

## Hồi quy và nhật ký

**Lỗi tìm được ở bộ kiểm thử.** Hai lần chạy dùng MySQL riêng nhưng cùng thư mục ảnh của Tomcat. File từ lần trước khiến kiểm tra rollback báo lỗi ở điều kiện thư mục rỗng (`webcam-terminal.log`). Đã sửa `scripts/verify-enforcement.ps1` để cấp thư mục ảnh riêng cho mỗi lần chạy, truyền cùng đường dẫn cho Tomcat và phép đối chiếu filesystem. Ca rollback, xóa thất bại, từ chối đọc ảnh hết hạn và dọn file mồ côi đã PASS khi chạy lại (`webcam-isolated.log`). Cũng trên lượt chạy này, một attempt có đủ kết quả MediaPipe trong MySQL, thông báo WS, số đếm trên Dashboard, liên kết trong review và HTTP 200 khi giảng viên mở đúng ảnh. Deadline thật đã kết thúc lượt và giải phóng track/worker.

| Kiểm tra | Kết quả | Log trong `.local/validation-7d4/` |
|---|---|---|
| Maven Wrapper offline clean package, WAR | PASS | build.log |
| Webcam, policy cũ/mới, debounce, retention, retry xóa, restart | PASS | webcam.log, webcam-release.log |
| HTTPS/WSS, quyền truy cập, CSRF, rollback, tải 7F.4 với JPEG | PASS chức năng, FAIL mục tiêu độ trễ | load.log |
| UX.1–UX.5, Edge 390/1280 | PASS | ux.log |
| Catalog, quyền sở hữu và phiên bản câu hỏi | PASS | catalog.log |
| Full regression và kiểm tra đồng thời hai reader dùng chung một JDBC snapshot | PASS | full.log |
| Camera vật lý, tỷ lệ false positive trên tập đại diện, IOPS thiết bị | NOT RUN | Checklist dưới đây |

Ba file kiểm thử được mở rộng gồm `scripts/Verify7F4.java` (tải JPEG và đo từng endpoint), `scripts/VerifyAttempts.java` (đối chiếu JDBC, HTTP, WS và ảnh) và `scripts/verify-attempt-browser.mjs` (Edge, MediaPipe và vòng đời thiết bị). Có thể tái chạy tải bằng `scripts/verify-7f4.ps1 -Label 7d4-webcam` sau khi build. Để chạy webcam, đặt `WEBCAM_UI_ONLY=1` trong tiến trình PowerShell chạy `scripts/verify-enforcement.ps1 -ExamUiOnly`. Runner tự tạo MySQL test cô lập.

## Checklist camera vật lý — NOT RUN

1. Dùng Edge trên localhost hoặc HTTPS tin cậy với người tham gia đồng ý. Ghi thiết bị, phiên bản Edge, độ phân giải, mức sáng và khoảng cách, dùng cùng máy và đề để đối chứng.
2. Thử phòng trống, một người và hai người với ánh sáng thuận/ngược, quay ngang, nghiêng đầu, che từng phần mặt. Lặp lại từng cảnh, ghi số lần dự kiến, số lần phát hiện và cảnh báo sai. So sánh trước/sau ngưỡng và khi trở lại bình thường.
3. Kiểm tra trang bắt đầu, trạng thái đang thi và ảnh trong Violation Review bằng tài khoản được phân quyền. Kiểm tra đề tắt camera và chế độ tùy chọn khi sinh viên chưa cấp quyền.
4. Quan sát đèn camera và worker trên Edge sau nộp bài, hết giờ, buộc nộp, đăng xuất ở tab khác, thu hồi phiên và ngắt thiết bị. Ghi thời gian giải phóng. Thử lại sau reload.
5. Chạy lặp đối chứng bật/tắt AI với cùng cảnh và chuỗi trả lời. Ghi CPU, RAM, FPS, độ trễ suy luận, autosave và heartbeat. Phân biệt số đo thiết bị thật với ảnh mẫu đưa qua canvas.

## Đối chứng hiệu năng 7D.4 trên Windows

Runner dùng MySQL loopback riêng, Tomcat và máy sinh tải trên cùng host. Mỗi chế độ bắt đầu bằng MySQL mới. Bốn tải lần lượt là 30 sinh viên/1 Dashboard, 50/3, 100/5 nhiều đề, 100/5 cùng đề. Tải sau cùng dùng năm kết nối của cùng giảng viên, mỗi sinh viên lưu bốn câu, có heartbeat, nộp bài và 10% lượt bị buộc nộp. Trong chế độ ảnh, mỗi sinh viên còn gửi một JPEG 320×240. E2E của runner tính từ timestamp hint cũ nhất của đợt cập nhật đến khi các REST panel hoàn tất, gồm debounce và hàng đợi client. Đây là mô phỏng client Dashboard, không đo thời gian trình duyệt vẽ giao diện.

Các lần chạy có `-OnlyLoad -ProfileLoad` ghi JFR Tomcat, bộ đếm đĩa Windows, CPU host và thống kê I/O InnoDB. Nhãn `7d4-off`, `7d4-events`, `7d4-webcam` chọn lần lượt tắt webcam, chỉ gửi event và gửi event kèm JPEG. Kết quả thô trong `.local/validation-7d4/`. Các file `closure-*.log` dùng WAR cũ với pool mặc định 24 ghi/16 đọc. `pool48-*.log` dùng cùng WAR và pool thử nghiệm 48 ghi/24 đọc.

| WAR cũ, 100 sinh viên cùng đề | Participants p95 ms | E2E p95 ms | Autosave p95 ms | Heartbeat p95 ms | Submit p95 ms |
|---|---:|---:|---:|---:|---:|
| OFF | 813 | 1745 | 505 | 460 | 350 |
| Event | 804 | 1484 | 581 | 545 | 320 |
| Event + JPEG | 626 | 1725 | 604 | 556 | 440 |
| Event + JPEG, pool 48 | 1145 | 1617 | 474 | 276 | 388 |

Tăng pool giúp một số thao tác ghi nhưng làm participants chậm hơn trong lượt JPEG; cấu hình ứng dụng vẫn dùng pool mặc định. Với ảnh, JFR ghi nhận 125 sự kiện FileForce trong EvidenceService, tổng 6713 ms và p95 172 ms trên các sự kiện đủ dài để ghi. Mã cũ thực hiện toàn bộ decode, encode và force bên trong transaction đang giữ session, lượt thi và connection ghi. Các lần chờ đủ dài tại pool của EvidenceService có p95 439 ms (207 mẫu); tại AttemptServlet là 441 ms. Trên cùng host, p95 của các mẫu trung bình ghi đĩa khoảng 1,3 ms trong lượt JPEG, queue p95 1, CPU host p95 khoảng 80%, ổ D còn khoảng 10–11 GiB trước chuỗi tải. Thời gian một lần force của JVM và số trung bình toàn volume đo hai đại lượng khác nhau. MySQL có 19 row lock waits ở tải JPEG 100 cùng đề, 0 aborted; hai plan participants đo riêng có thời gian tại root 23–26 ms. Chưa có căn cứ kết luận SSD hỏng, thiếu dung lượng là nguyên nhân duy nhất hay truy vấn cần index mới.

Bản sửa trả connection và khóa trước khi xử lý JPEG, sau đó revalidate quyền, hạn thi, policy, event và quota dưới khóa tại transaction ghi. File chỉ đọc được qua metadata đã commit. Nếu kết quả commit không chắc chắn, chỉ xóa sau khi xác minh file không được tham chiếu. Các điều kiện bảo toàn dữ liệu, quota và thời hạn lưu giữ nguyên theo webcam contract.

### WAR sau sửa

p95 tính bằng mili giây. Bốn lượt chạy tuần tự dùng pool mặc định và cùng WAR SHA-256 E9570B082530448B967087117E6776B390DB9E844AC1BBB31F5E3AF656DC0B6F.

| Log | Tải | Participants | E2E | Autosave | Heartbeat | Submit | WS |
|---|---|---:|---:|---:|---:|---:|---:|
| final-1-7d4-off | 30SV_1T | 68 | 1058 | 49 | 62 | 36 | 113 |
| final-1-7d4-off | 50SV_3T | 33 | 868 | 18 | 14 | 86 | 97 |
| final-1-7d4-off | 100SV_5T_MULTI | 60 | 720 | 14 | 10 | 158 | 96 |
| final-1-7d4-off | 100SV_5WS_SINGLE | 23 | 940 | 15 | 9 | 106 | 98 |
| final-2-7d4-events | 30SV_1T | 73 | 1158 | 56 | 47 | 65 | 165 |
| final-2-7d4-events | 50SV_3T | 98 | 795 | 15 | 10 | 76 | 98 |
| final-2-7d4-events | 100SV_5T_MULTI | 461 | 1062 | 721 | 180 | 192 | 118 |
| final-2-7d4-events | 100SV_5WS_SINGLE | 762 | 1176 | 885 | 138 | 1414 | 158 |
| final-3-7d4-webcam | 30SV_1T | 76 | 1135 | 60 | 59 | 80 | 145 |
| final-3-7d4-webcam | 50SV_3T | 59 | 821 | 27 | 16 | 87 | 110 |
| final-3-7d4-webcam | 100SV_5T_MULTI | 40 | 746 | 31 | 19 | 96 | 129 |
| final-3-7d4-webcam | 100SV_5WS_SINGLE | 46 | 728 | 23 | 14 | 85 | 104 |
| final-4-7d4-webcam | 30SV_1T | 75 | 1111 | 73 | 49 | 47 | 287 |
| final-4-7d4-webcam | 50SV_3T | 43 | 832 | 25 | 19 | 79 | 101 |
| final-4-7d4-webcam | 100SV_5T_MULTI | 36 | 753 | 37 | 19 | 84 | 130 |
| final-4-7d4-webcam | 100SV_5WS_SINGLE | 47 | 1087 | 31 | 17 | 111 | 103 |

### Kiểm tra tái lập bằng cặp WAR chạy sát nhau

Bản cũ đóng gói từ HEAD trong thư mục riêng, bản mới là WAR ở trên. Cả hai chạy JPEG, pool mặc định, cùng runner, JFR và cơ sở dữ liệu mới.

| Log | Tải | Participants | E2E | Autosave | Heartbeat | Submit | WS |
|---|---|---:|---:|---:|---:|---:|---:|
| paired-1 | 30SV_1T | 2267 | 3450 | 1070 | 1044 | 59 | 1359 |
| paired-1 | 50SV_3T | 1655 | 3556 | 1519 | 1048 | 1199 | 368 |
| paired-1 | 100SV_5T_MULTI | 2265 | 3584 | 3092 | 2111 | 2474 | 509 |
| paired-1 | 100SV_5WS_SINGLE | 59 | 808 | 78 | 55 | 111 | 209 |
| paired-2 | 30SV_1T | 2966 | 5700 | 1383 | 603 | 715 | 1920 |
| paired-2 | 50SV_3T | 2322 | 3409 | 1173 | 826 | 1075 | 585 |
| paired-2 | 100SV_5T_MULTI | 1799 | 3386 | 1939 | 1270 | 3232 | 815 |
| paired-2 | 100SV_5WS_SINGLE | 2882 | 8484 | 1001 | 976 | 1387 | 325 |

**FAIL về tính tái lập hiệu năng.** paired-1 là WAR cũ, paired-2 là WAR mới. Trong JFR toàn chuỗi, 118 lần force dài ở bản cũ có p95 397 ms khi còn giữ khóa. 167 lần ở bản mới có p95 395 ms, toàn bộ nằm ngoài khóa và connection. Các lần park đủ dài khi AttemptServlet mượn pool có p95 1605 → 932 ms; EvidenceService 1705 → 919 ms, nhưng số lần park của EvidenceService tăng 189 → 506. Phép kiểm tra quyền và quota hai lần có chi phí. Không có bằng chứng tổng thời gian phản hồi giảm ổn định.

MySQL ghi nhận tổng thời gian COMMIT khoảng 268 → 277 giây cho 4696 → 4891 lệnh trong toàn chuỗi (cộng thời gian của các request song song). Digest truy vấn Dashboard đứng kế sau COMMIT: 242 → 174 giây, trong đó MySQL báo lock time dưới 0,4 giây. Ổ D là SOLIDIGM SSDPFINW512GZL NVMe. Trong phép đo cặp này, p95 của số trung bình ghi volume theo mẫu là 6,7 → 8,5 ms, CPU host 80,7 → 81,7%. Trong cả hai bản có chờ pool và chờ I/O thực. Chưa quy toàn bộ phần đuôi độ trễ cho SSD hay cho SQL. Mỗi cấu hình chạy ở thời điểm khác nhau trên máy dùng chung; p95 giữa các lượt không phải hiệu ứng nhân quả của riêng mã ứng dụng.

Tất cả bốn mức tải của cặp này hoàn tất, đối chiếu bốn câu đã lưu cho từng lượt, điểm, lượt buộc nộp, trạng thái terminal, ảnh và số sự kiện. Hai heartbeat được gửi theo kịch bản (chỉ một trước khi buộc nộp) và phải được xác nhận 204. Hàng đợi có độ trễ cao; chưa đạt tiêu chí không dồn hàng. Log WS, HTTP, EXPLAIN, JFR và MySQL digest nằm trong thư mục profile do mỗi log chỉ ra. Camera vật lý vẫn chờ nghiệm thu thủ công.

### Kết luận trên artifact cuối

| Hạng mục | Kết quả | Nhật ký trong .local/validation-7d4 |
|---|---|---|
| Maven clean package | PASS | recovery-build.log |
| Webcam, quyền, quota, rollback, ảnh hết hạn, restart | PASS | recovery-retry-webcam.log |
| Full regression, gồm UX.1, transaction và WebSocket | PASS | recovery-full.log |
| Catalog MySQL/HTTP | PASS | closure-catalog.log |
| Suite Edge UX.1–UX.5 riêng | FAIL — timeout 90 giây hai lần tại bước catalog UI của UX.2; UX.3–UX.5 chưa chạy đến trong suite này | closure-ux.log, closure-ux-final.log |
| Tính toàn vẹn ở tải 30/50/100 | PASS | paired-1.log, paired-2.log |
| Độ trễ Dashboard ổn định dưới mục tiêu | FAIL | final-3-7d4-webcam.log, final-4-7d4-webcam.log, paired-2.log |
| Camera vật lý | NOT RUN — người dùng nghiệm thu thủ công | Checklist ở trên |

Trạng thái 7D.4 là PARTIAL. Chưa xác định nguyên nhân cụ thể vì sao Edge vượt timeout ở bước catalog UI. Không dùng kết quả UX PASS của WAR trước để thay cho kết quả lần này.

### Nghiệm thu ổn định cuối 7D.4 · 30/11/2026

**WAR nghiệm thu** `A48C95219D4CB5E98396D09B21E64499686911067A75F5785DBB2A84FC223A58`. Maven offline package thành công (`stabilize-build.log`). Bảng phía trên ghi lịch sử của WAR `E957…`. Log và ảnh dưới đây nằm trong `.local/validation-7d4/`. Các phép thử dùng tài khoản giả và MySQL loopback riêng.

**UX.1–UX.5 — PASS.** Edge đã mở đúng màn hình “Sửa ngân hàng câu hỏi” (`release-ux2.png`). CDP ghi nhận POST xung đột 409, sau đó sửa thành công 204, GET fragment 200, tạo câu hỏi, sửa hai lần, công bố và lưu trữ. Access log Tomcat xác nhận hai POST cuối trả 204. Phiên hết hạn quay lại trang login như dự kiến. Trong UX.2, focus được giữ, độ lệch cuộn 0 px ở cả 390 và 1280 px, hai request mỗi lần sửa. Không có exception JavaScript được CDP báo trong luồng này. Các bước UX.1, UX.3–UX.5 và phép đối chiếu MySQL cũng hoàn tất (`release-ux.log`, `release-ux-access.log`, `release-ux-server.log`).

Hai profile Edge của lần FAIL cũ đã tạo `DevToolsActivePort`, nhưng log chỉ chứng minh JVM hết 90 giây chờ Node. Không còn trace mạng, console hay ảnh của đúng thời điểm treo để xác định thao tác gây lỗi. Trước bản sửa race dưới đây, chính WAR `E957…` cũng đi hết UX.2 với timeout cũ (`stabilize-ux.log`). Runner nay ghi đường dẫn và status HTTP, loại thông báo console, ảnh editor và lỗi lệnh CDP quá hạn ở UX.2. Khi watchdog hết hạn, runner thu dọn cả tiến trình con. Không tìm thấy lỗi giao diện tái hiện được.

**EvidenceService — PASS các ca đã chạy.** Test dùng connection factory của fixture để đổi trạng thái sau `force` và ngay trước lần mượn connection thứ hai. Với thu hồi phiên và deadline đã đến, test quan sát được đúng một JPEG trước kiểm tra cuối, sau đó không còn file và không có metadata. Ca thứ ba đặt tuổi file tạm hơn một giờ rồi chạy bộ quét thật trong cùng khoảng trống. Upload bị từ chối khi file đã mất. Khi upload và bộ quét đến theo thứ tự ngược lại, khóa sự kiện giữ bước kiểm tra tham chiếu đến sau commit. Nhánh xử lý commit mất phản hồi cũng lấy khóa này. Việc ngắt đường truyền đúng lúc MySQL trả kết quả COMMIT chưa được tiêm lỗi trực tiếp.

Hai yêu cầu HTTP đồng thời cho hai sự kiện cùng lượt nhận một 204 và một 429; retry sự kiện đã lưu nhận 204. Suite kiểm tra giới hạn 30 ảnh kể cả ảnh đã purge, rollback do trigger, xóa lỗi rồi retry, đọc ảnh hết hạn và đối chiếu filesystem (`release-evidence.log`). Không cần migration.

**Phân tích đợt chậm lịch sử.** Cùng WAR `E957…`, cùng tải 100 sinh viên/5 Dashboard một đề. Số GC dưới đây của riêng tầng tải, các số JFR và InnoDB còn lại bao quát cả bốn tầng. Giá trị p95 JFR chỉ tính trên các sự kiện được ghi.

| Số đo | final-3 | final-4 | paired-2 |
|---|---:|---:|---:|
| Participants p95 (ms), số mẫu | 46 (60) | 47 (57) | 2882 (45) |
| Dashboard E2E p95 (ms), số mẫu | 728 (50) | 1087 (47) | 8484 (59) |
| Thời gian GC của tầng tải (ms) | 12 | 8 | 70 |
| Chờ socket MySQL p95 trong Tomcat (ms) | 9 | 10 | 214 |
| Park khi AttemptServlet mượn connection p95 (ms) | 51 | 64 | 932 |
| Force JPEG p95 (ms), số sự kiện | 37 (3) | 32 (10) | 395 (167) |
| InnoDB data file / redo log, tổng thời gian chờ (s) | 1,20 / 4,23 | 1,21 / 3,98 | 33,50 / 21,16 |
| D: trống trước tải (GiB) | 14,33 | 14,11 | 13,04 |

Nguồn: `release-historical-jfr.txt`, `mysql-io.txt` trong từng profile, `RESOURCES` và histogram trong ba log. Ở paired-2, các panel summary/events cũng lên 1573/1732 ms p95. Thời gian GC tối đa một lần trong toàn JFR là 29 ms. Pool ghi bị dồn hàng, I/O đồng bộ và truy cập DB cùng chậm. Dashboard tính E2E từ hint cũ nhất đến lúc runner quan sát cả đợt REST hoàn tất, bao gồm debounce và thời gian đợi executor ba luồng của mỗi Dashboard. Các p95 lấy từ những tập mẫu khác nhau nên không cộng trừ được để phân bổ 8484 ms. Các số đo khoanh vùng thời gian chờ nhưng chưa xác định tiến trình nền, thiết bị hay câu SQL cụ thể gây biến động.

#### Đối chứng đảo thứ tự và kết luận

Bốn lượt tuần tự chạy cùng runner 7d4-webcam, mỗi lượt có MySQL và Tomcat scratch mới, pool mặc định, cùng bốn tầng tải, JFR và bộ đếm đĩa. SHA-256 WAR đối chứng cũ là 499B09D202BF2B0F6BD8453E38A42FF0452EED0C66AC6A22B7112EFD0CC7BE7C. MySQL 9.6.0 giữ innodb_flush_log_at_trx_commit=1, sync_binlog=1 và max_connections=200 trong cả bốn lượt. Log release-1-new, release-2-old, release-3-old, release-4-new chỉ ra thư mục profile tương ứng.

| Lượt tại 100 sinh viên cùng đề | Participants p95 ms | E2E p95 ms | Autosave p95 ms | Heartbeat p95 ms | Submit p95 ms | GC cả tầng ms | D: trống trước tải GiB | Ghi đĩa p95 ms¹ |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 mới | 1370 | 3290 | 1315 | 1185 | 1120 | 96 | 16,43 | 2,83 |
| 2 cũ | 595 | 1972 | 758 | 977 | 212 | 21 | 16,18 | 8,24 |
| 3 cũ | 340 | 1459 | 118 | 144 | 118 | 12 | 15,93 | 6,18 |
| 4 mới | 1040 | 2250 | 631 | 598 | 1064 | 19 | 15,68 | 3,96 |

¹ p95 của các mẫu độ trễ ghi trung bình toàn volume, lấy mỗi giây trong toàn profile. Máy còn chạy Java của IDE, Edge và dịch vụ MySQL riêng. Kiểm tra PID/cổng trong lúc tải chỉ thấy một cụm scratch đang hoạt động. Sau lượt cuối, bốn cổng test 13367/13368/18085/18086 đều không còn listener. Danh sách tiến trình trước/sau, hash WAR và cấu hình MySQL nằm trong từng profile.

**PASS toàn vẹn** ở 16/16 tầng, 0 lỗi mạng, 0 HTTP 5xx và 0 HTTP 429. Ở mỗi lượt 100 sinh viên cùng đề, runner xác nhận 400 lần lưu, 190 heartbeat, 90 submit thường, 10 lượt buộc nộp, 100 lượt đã chấm và một JPEG mỗi lượt. Suite Evidence cũng PASS sau restart. Hai suite chức năng đều exit 0 (release-functional.txt).

**FAIL độ trễ.** WAR mới chậm hơn WAR cũ ở participants và E2E trong cả hai cặp đảo thứ tự. Chưa cô lập được chi phí từng thay đổi trên đường xử lý; độ trễ ghi trung bình của volume thậm chí cao hơn ở hai lượt WAR cũ. Chưa có căn cứ quy nguyên nhân gốc cho SSD, tăng pool hoặc thay đổi mức bền vững giao dịch. Dừng profiling tại đây. **NOT RUN** camera vật lý do người dùng nghiệm thu.
