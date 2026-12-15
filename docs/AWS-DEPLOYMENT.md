# Triển khai AWS Production

Production chạy trên EC2 Ubuntu với Tomcat 10.1, Java 21, MySQL 8.0 và schema V17. Caddy phục vụ HTTPS tại `dut-online-exam.duckdns.org`. Tomcat nhận HTTP từ loopback cổng 8080. WAR nằm tại `/var/lib/tomcat10/webapps/online-exam.war`. Thông số SSH và artifact Mobile nằm trong `scripts/aws/production.psd1`. Đường dẫn trên EC2 nằm trong `scripts/aws/production.sh`.

## Lệnh PowerShell

Chạy từ thư mục gốc repo. Transport mặc định là SSM qua profile `online-exam-ops` và EC2 Instance ID. OpenSSH dùng tài khoản `ubuntu`, key trong `$env:USERPROFILE/Downloads/online-exam-key.pem` và host key verification nghiêm ngặt. Để chủ động dùng SSH công khai, truyền `-Transport Direct` và tùy chọn `-SshHost`. Cả hai đường hỗ trợ `-KeyPath` và `-HostKeyAlias`.

```powershell
.\scripts\status-aws.ps1
.\scripts\logs-aws.ps1 -Minutes 60
.\scripts\deploy-aws.ps1 -Mobile -LocalOnly
.\scripts\deploy-aws.ps1 -Mobile
.\scripts\deploy-aws.ps1 -Build -LocalOnly
.\scripts\deploy-aws.ps1 -Build
.\scripts\backup-aws.ps1
.\scripts\rollback-aws.ps1 -BackupId '<verified-backup-id>'
```

Máy hiện lưu key đã xác minh dưới alias `47.128.255.180` trong known_hosts. Cấu hình dùng alias đó để xác minh key và vẫn kết nối qua DNS. Khi chuyển pin sang hostname, cập nhật `SshHostKeyAlias` hoặc chỉ định `-HostKeyAlias dut-online-exam.duckdns.org`. Xác minh fingerprint bằng một kênh quản trị đáng tin cậy khi thay host key. EC2 cần `sudo -n`, MySQL root socket, Bash, Python 3.11+, flock, gzip và dung lượng đĩa phù hợp. Status in checksum trên đĩa và kiểm asset HTTP/HTTPS đang phục vụ. Deploy preflight kiểm thêm topology. Logs chỉ in số dòng theo unit/mức độ và khoảng thời gian, giữ nội dung journal tại EC2.

Chế độ `-Mobile` dùng WAR và checksum đã pin. Chế độ `-War <path> -Sha256 <sha256>` yêu cầu checksum do người phát hành xác nhận và bản phát hành đã được kiểm thử với V15. `-Build` dùng JDK 21+ và Maven Wrapper trong thư mục build riêng, có thể chỉ định bản Maven đã cài qua `-MavenPath <mvn.cmd>`. Kiểm tra V15 đối chiếu ba cột lease, ENUM mới và bảng cốt lõi. Đây là kiểm tra dấu hiệu tương thích schema, cùng version artefact đã nghiệm thu.

Khi đã được người dùng cho phép thực hiện thao tác tương ứng:

```powershell
.\scripts\backup-aws.ps1 -Apply -ConfirmProduction BACKUP
.\scripts\deploy-aws.ps1 -Build -Apply -ConfirmProduction DEPLOY
.\scripts\rollback-aws.ps1 -BackupId '<verified-backup-id>' -Apply -ConfirmProduction ROLLBACK
```

Lệnh triển khai **WAR Mobile đã bàn giao** sau khi hoàn tất bootstrap admission gate và quyền deploy được cấp:

```powershell
.\scripts\deploy-aws.ps1 -Mobile -HostKeyAlias 47.128.255.180 -Apply -ConfirmProduction DEPLOY
```

Dạng khai báo rõ artifact và checksum:

```powershell
.\scripts\deploy-aws.ps1 -War 'target/mobile-camera-delivery/online-exam.war' -Sha256 'ACE92CB2DA330ECF5872EF663BA3EC87DB7ED41FF315E06499E01D017231EEE0' -HostKeyAlias 47.128.255.180 -Apply -ConfirmProduction DEPLOY
```

## AWS.3B · Session Manager

Script PowerShell hỗ trợ `-Transport Ssm` để SSH/SCP vào đúng EC2 `i-029e2e23717efcf26`, region `ap-southeast-1`. Cổng SSH trên máy chủ vẫn phục vụ `sshd`, còn đường truyền đi qua Session Manager. OpenSSH dùng cùng key và pin host key dưới alias `47.128.255.180`. Alias chỉ tra `known_hosts`. Nếu mất pin, xác minh fingerprint từ một kênh quản trị đáng tin cậy trước khi thêm lại. SSM không tự đổi sang SSH trực tiếp nếu profile, agent, proxy hoặc host key lỗi. [SSH qua Session Manager](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-getting-started-enable-ssh-connections.html)

### Bật AWS và đăng nhập Windows

1. Trong **EC2 → Instances → online-exam-server → Security**, xác nhận instance ID và role `OnlineExamEC2Role`. Trong **IAM → Roles → OnlineExamEC2Role → Add permissions → Attach policies**, thêm `AmazonSSMManagedInstanceCore` nếu thiếu. Giữ nguyên instance profile và policy S3. EC2 cần outbound HTTPS 443 đến `ssm.ap-southeast-1.amazonaws.com` và `ssmmessages.ap-southeast-1.amazonaws.com`. Agent cũ có thể cần `ec2messages`. Tận dụng đường outbound hiện có. [Quyền của SSM Agent](https://docs.aws.amazon.com/systems-manager/latest/userguide/setup-instance-permissions.html) · [Endpoint SSM](https://docs.aws.amazon.com/systems-manager/latest/userguide/systems-manager-setting-up-messageAPIs.html)
2. Dùng đường quản trị hiện tại để kiểm tra `sudo snap list amazon-ssm-agent` và `sudo snap services amazon-ssm-agent`. Nếu chưa có cả bản snap lẫn bản deb, chạy `sudo snap install amazon-ssm-agent --classic` trên Ubuntu 24.04. Nếu snap đã cài nhưng bị tắt, chạy `sudo snap start --enable amazon-ssm-agent`. Giữ một bản Agent duy nhất. Kiểm tra lỗi bằng `sudo journalctl -u snap.amazon-ssm-agent.amazon-ssm-agent.service --since '15 minutes ago'` và số liệu với `systemctl show snap.amazon-ssm-agent.amazon-ssm-agent.service -p MemoryCurrent -p CPUUsageNSec`. Không cần restart ứng dụng. [SSM Agent trên Ubuntu](https://docs.aws.amazon.com/systems-manager/latest/userguide/agent-install-ubuntu-64-snap.html)
3. Trong region **Singapore (ap-southeast-1)**, mở **Systems Manager → Documents → Create command or session**, chọn **Session document**, đặt tên `OnlineExam-MySQLPortForwarding` và dán JSON từ `scripts/aws/mysql-port-forwarding.json`. Có thể tạo bằng CLI từ thư mục gốc repo bằng quyền setup đã có. [Tạo SSM document trong Console](https://docs.aws.amazon.com/systems-manager/latest/userguide/create-ssm-console.html)

   ```powershell
   aws ssm create-document --profile 'your-setup-profile' --region ap-southeast-1 --name OnlineExam-MySQLPortForwarding --document-type Session --document-format JSON --content file://scripts/aws/mysql-port-forwarding.json
   ```

4. Dùng `scripts/aws/ssm-operator-policy.example.json` cho role hoặc permission set **người vận hành**. Đổi `REPLACE_ACCOUNT_ID` thành account ID thật. Chỉ cấp document phù hợp từng người. Profile Workbench chỉ cần document MySQL, còn profile deploy cần `AWS-StartSSHSession`. Giữ điều kiện theo owner/target cho kênh dữ liệu và đóng phiên. `DescribeInstanceInformation` cần `Resource: "*"` và đã giới hạn region. Kiểm tra quyền hiệu lực của role để tránh quyền `StartSession` rộng từ policy khác. Document MySQL cố định đích 3306, chỉ cho chọn cổng local. Document SSH do AWS quản lý có tham số cổng, nên chỉ cấp cho người đã có quyền quản trị EC2. [IAM cho Session Manager](https://docs.aws.amazon.com/systems-manager/latest/userguide/getting-started-restrict-access-examples.html) · [Session document](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-schema.html)
5. Với tài khoản hiện chưa dùng IAM Identity Center, vào **IAM → Policies → Create policy → JSON** và lưu policy ở bước 4, ví dụ tên `OnlineExamSSMOperator`. Vào **IAM → Users → Create user**, tạo `online-exam-ops` dùng Console, rồi gắn hai policy `OnlineExamSSMOperator` và `SignInLocalDevelopmentAccess`. Trong **Security credentials → Multi-factor authentication**, đăng ký MFA cho danh tính đó. Nếu bắt buộc đổi mật khẩu ngay lần đăng nhập đầu, bảo đảm user có quyền tự đổi mật khẩu theo chính sách tài khoản. Tạo user này riêng với IAM user S3. Dùng thông tin đăng nhập Console và MFA để lấy credential CLI ngắn hạn, không tạo access key.
6. Cài AWS CLI v2 (từ 2.32.0) và Session Manager Plugin trên Windows. Mở lại VS Code và PowerShell sau khi cài để nhận PATH. Plugin Windows cần quyền Administrator lúc cài. Các script không đọc credential trong `.env` của ứng dụng. Chạy các lệnh dưới đây và chọn đúng phiên Console của `online-exam-ops` trong trình duyệt. Nếu đã có IAM Identity Center, có thể dùng `aws configure sso --profile online-exam-ops` và `aws sso login --profile online-exam-ops` thay cho `aws login`. Region của cổng SSO có thể khác region EC2. [AWS CLI v2](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html) · [Plugin Windows](https://docs.aws.amazon.com/systems-manager/latest/userguide/install-plugin-windows.html) · [Đăng nhập CLI bằng Console](https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sign-in.html)

   ```powershell
   aws --version
   session-manager-plugin --version
   aws configure set region ap-southeast-1 --profile online-exam-ops
   aws login --profile online-exam-ops
   aws sts get-caller-identity --profile online-exam-ops --query Arn --output text
   ```

### Nghiệm thu và sử dụng

```powershell
aws ssm describe-instance-information --profile online-exam-ops --region ap-southeast-1 --filters Key=InstanceIds,Values=i-029e2e23717efcf26 --query 'InstanceInformationList[].[InstanceId,PingStatus,AgentVersion]' --output table
. .\scripts\aws\common.ps1
Initialize-AwsSsh -Transport Ssm
& $script:AwsSsh @script:AwsOptions $script:AwsTarget 'id -un'

.\scripts\status-aws.ps1 -Transport Ssm
.\scripts\logs-aws.ps1 -Transport Ssm -Minutes 60
.\scripts\deploy-aws.ps1 -Transport Ssm -Mobile
.\scripts\backup-aws.ps1 -Transport Ssm
.\scripts\rollback-aws.ps1 -Transport Ssm -BackupId '<verified-backup-id>'
.\scripts\connect-db-aws.ps1
```

Nếu profile khác mặc định, dùng `-AwsProfile <profile>` cùng `-Transport Ssm`. Các tác vụ AWS trong VS Code chọn SSM và profile `online-exam-ops`. Ctrl+Shift+B vẫn chạy Local. Khi terminal báo tunnel sẵn sàng, tạo kết nối Workbench kiểu **Standard TCP/IP** tới `127.0.0.1:13306`. Nếu cổng bận, truyền `-LocalPort`. Dùng tài khoản MySQL riêng có quyền SELECT vừa đủ cho các bảng cần xem và thử `SELECT 1;`. Giữ cửa sổ tunnel mở khi dùng Workbench rồi nhấn Ctrl+C để đóng phiên. Cổng MySQL trên EC2 tiếp tục bind loopback.

Để kiểm SCP, tạo thư mục riêng bằng `Invoke-AwsSsh 'umask 077; mktemp -d /tmp/online-exam-ssm-test.XXXXXXXX'`. Dùng `scp @script:AwsOptions` để tải một fixture lên thư mục đó rồi tải về một đường dẫn local khác. So hai hash bằng `Get-FileHash -Algorithm SHA256`. Dọn đúng fixture và thư mục thử nghiệm sau khi kiểm.

Credential hết hạn thì đăng nhập lại bằng `aws login` hoặc `aws sso login` tùy profile. Nếu Agent offline, kiểm tra profile EC2, quyền, dịch vụ và outbound 443. Khi mất SSM giữa deploy, kết nối lại và chạy `status` để đọc gate owner, checksum và lịch sử trước khi chọn recovery. Không chạy lại thao tác có ghi khi chưa biết kết quả lần trước. Cơ chế xử lý SIGHUP/TERM và recovery trên EC2 dùng chung cho cả hai transport.

CloudTrail ghi sự kiện API quản trị như StartSession/TerminateSession. Session Manager không lưu nội dung lệnh SSH, tệp SCP hoặc truy vấn trong tunnel. Xem log xác thực `sshd` và lịch sử deploy để truy vết vận hành. Chỉ gỡ inbound SSH 22 sau khi xác nhận node Online, SSH/SCP, các dry-run, tunnel và truy vấn SELECT, HTTPS, quyền media/evidence và đường khôi phục độc lập. Giữ `sshd` chạy. Nếu phải khôi phục SSH trực tiếp, thêm lại TCP 22 giới hạn IP quản trị hiện tại qua Console và dùng pin host key đã xác minh. [Giới hạn audit Session Manager](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-logging.html)

**Trạng thái 02/12/2026 · PASS theo phạm vi chốt.** Profile đã đăng nhập, Agent 3.3.4793.0 Online theo kiểm tra của người vận hành. SSH, SCP hai chiều khớp SHA-256 và deploy dry-run qua SSM đã PASS trên EC2. Instance role thực hiện HEAD thành công trên một object câu hỏi và một object evidence hiện có. Tunnel loopback 13306 nhận được MySQL greeting thật, và `SELECT 1` trên EC2 trả 1. Người vận hành bỏ qua nghiệm thu Workbench. Khi hết hạn, chạy `aws login --profile online-exam-ops` rồi mở lại phiên. Chưa gỡ inbound SSH.

## AWS.4 · DuckDNS Auto Update

`online-exam-duckdns.timer` đã cài, enable và active trên đúng EC2. Timer chạy sau khi boot và theo mốc mỗi 5 phút. Updater xác minh instance ID và IPv4 công khai qua IMDSv2, rồi gọi HTTPS API của DuckDNS. Service chờ file token trước khi chạy, và nhật ký chỉ ghi kết quả tổng quát và IP. Không cần khởi động lại EC2 hay dịch vụ ứng dụng. [DuckDNS API](https://www.duckdns.org/spec.jsp) · [EC2 IMDSv2](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/configuring-instance-metadata-service.html)

Nhập token trực tiếp vào phiên EC2 có TTY. Từ PowerShell trong thư mục dự án:

```powershell
. .\scripts\aws\common.ps1
Initialize-AwsSsh
& $script:AwsSsh -t @script:AwsOptions $script:AwsTarget 'sudo -n /bin/bash'
```

Trong shell root, chạy block dưới đây và dán token vào lời nhắc ẩn. Không gõ token vào dòng lệnh hay lưu vào file local. File tạm được tạo trong thư mục cấu hình Production với umask 077 và đổi tên nguyên tử.

```bash
(
  set -e
  umask 077
  IFS= read -r -s -p 'DuckDNS token: ' token
  printf '\n'
  [[ $token =~ ^[A-Za-z0-9-]{16,128}$ ]]
  temp=$(mktemp /etc/online-exam/.duckdns-token.XXXXXXXX)
  trap 'rm -f -- "$temp"' EXIT
  printf '%s\n' "$token" > "$temp"
  unset token
  chmod 600 "$temp"
  mv -T -- "$temp" /etc/online-exam/duckdns.token
  systemctl start online-exam-duckdns.service
)
journalctl -u online-exam-duckdns.service -n 10 --no-pager
getent ahostsv4 dut-online-exam.duckdns.org
curl -fsS --max-time 12 -o /dev/null -w '%{http_code}\n' https://dut-online-exam.duckdns.org/online-exam/login
exit
```

Đối chiếu DNS với `/usr/local/sbin/online-exam-duckdns --check-ip`. Nếu cần dừng cập nhật, chạy `sudo systemctl disable --now online-exam-duckdns.timer`. **PASS 02/12/2026.** Token thuộc root:root mode 0600, timer active và journal ghi API chấp nhận IPv4 `47.128.255.180`. Người vận hành đã đối chiếu DNS. HTTPS trả 200.

## Admission gate và vòng đời deploy

**Trạng thái EC2 ngày 02/12/2026** — AWS.1C đã bootstrap thành công. Gate đang mở, Tomcat giữ nguyên invocation và WAR trước bootstrap. WAR Mobile đã qua deploy dry-run. Các bước bootstrap bên dưới dành cho instance mới hoặc khôi phục hạ tầng. Deploy và rollback tiếp tục từ chối nếu gate thiếu, sai định nghĩa hoặc đang bị một run khác giữ.

Mọi đường mở lượt mới hiện đi từ `POST /student/attempts` với `action=start` tới `AttemptService.start` và `AttemptDao.create`. Các lần chuẩn bị hoặc tiếp tục lượt đã có không tạo thêm hàng. Gate đặt ở trigger `BEFORE INSERT ON exam_attempts`, dùng một hàng InnoDB. Mỗi lượt được nhận giữ khóa chia sẻ trên hàng gate đến cuối transaction. Lệnh đóng lấy khóa độc quyền, chờ các lượt đó commit hoặc rollback. Request chưa qua trigger sẽ bị từ chối sau khi gate đóng, kể cả gọi thẳng vào Tomcat. Retry với một lượt đã có, heartbeat, autosave và submit tiếp tục dùng luồng cũ. Trạng thái gate nằm trong MySQL xuyên suốt restart Tomcat và đổi WAR. [MySQL locking reads](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking-reads.html)

Hook `/usr/local/sbin/online-exam-admission-gate` là file thường thuộc root, mode 700 hoặc 755. Hook kiểm định nghĩa trigger, bảng và hàng singleton trước khi thao tác. Trigger dùng quyền DEFINER trên schema vận hành `online_exam_admission_ops`. Tài khoản ứng dụng giữ nguyên quyền trên `online_exam_prod` và không được cấp quyền trên schema vận hành. Việc tách schema cũng bảo vệ các kết nối JDBC đã mở. [MySQL GRANT](https://dev.mysql.com/doc/refman/8.0/en/grant.html)

| Lệnh | Điều kiện thành công |
|---|---|
| `check`, `open`, `status` | Chỉ đọc. Xác minh gate, kiểm trạng thái mở hoặc xem owner và thời điểm đóng UTC. |
| `acquire <run-id>` | Đóng mọi đường bắt đầu lượt thi mới, chờ các yêu cầu admission đã vào xử lý kết thúc, và ghi nhận chủ sở hữu là run ID này. Gate phải còn hiệu lực xuyên suốt việc Tomcat dừng và khởi động. |
| `held <run-id>` | Xác nhận cả quyền sở hữu lẫn việc chặn admission đang thực thi. |
| `release <run-id>` | Khôi phục admission của đúng run ID. Có thể gọi lại an toàn nếu lần acquire chưa thành công hoặc lần release đã hoàn tất. |

Công cụ từ chối dừng Tomcat khi còn hàng `IN_PROGRESS`, kể cả hàng đã quá hạn chưa được luồng nghiệp vụ kết thúc. Nếu phát hiện một lượt vừa được tạo khi đóng gate, công cụ mở lại admission của chính run đó rồi hủy deploy. Công cụ không tự kết thúc lượt.

Sau khi xác nhận, công cụ upload vào staging riêng, lấy khóa `flock` dùng chung với backup và rollback, kiểm kích thước và SHA-256 trên bản sao riêng của root, đóng gate rồi đọc lại trạng thái lượt thi. Sau backup đã xác minh, công cụ kiểm tra lại gate, schema, lượt thi và mới dừng Tomcat. WAR được đổi tên nguyên tử trên cùng filesystem. Thư mục exploded cũ được dời khỏi appBase để Tomcat triển khai từ WAR mới. Caddy tiếp tục chạy.

Readiness yêu cầu InvocationID mới, đúng topology, đúng checksum WAR và các asset trả thực tế ở loopback lẫn HTTPS, kiểm tra thư mục exploded nếu có, heartbeat HTTP 405 và Dashboard yêu cầu đăng nhập. Probe đăng nhập dùng form và CSRF thật với địa chỉ ngẫu nhiên dưới `example.invalid`. Kết quả 401 xác nhận đường JDBC đã chạy và từ chối tài khoản. Công cụ không ghi cookie, CSRF hoặc nội dung phản hồi ra log. WSS/WebRTC và luồng đăng nhập thành công vẫn được kiểm riêng trên tài khoản nghiệm thu.

## Bootstrap lần đầu trên EC2

Thực hiện trong cửa sổ được phép, sau khi `status-aws.ps1` xác nhận V15 và backup thật hoàn tất. SQL thêm một schema vận hành có một bảng trạng thái, cùng trigger trên bảng lượt thi. SQL nằm ngoài migration V1–V15, chạy thủ công một lần với quyền quản trị. Gate khởi tạo mở. Bootstrap giữ nguyên trạng thái nếu chạy lại và giới hạn thời gian chờ metadata lock. Khi DDL thất bại, dừng, kiểm tra metadata/grant và chạy lại sau khi xử lý nguyên nhân. Không replay migration ứng dụng hoặc nới cấu hình binary log để vượt lỗi quyền.

```powershell
.\scripts\backup-aws.ps1 -Apply -ConfirmProduction BACKUP
$identity = Join-Path $env:USERPROFILE 'Downloads/online-exam-key.pem'
$awsArgs = @('-o','StrictHostKeyChecking=yes','-o','HostKeyAlias=47.128.255.180','-o','IdentitiesOnly=yes','-i',$identity)
$awsHost = 'ubuntu@dut-online-exam.duckdns.org'
$upload = (& ssh @awsArgs $awsHost 'umask 077; mktemp -d /home/ubuntu/online-exam-gate.XXXXXXXX').Trim()
if ($LASTEXITCODE -ne 0 -or $upload -notmatch '^/home/ubuntu/online-exam-gate\.[a-zA-Z0-9]+$') { throw 'Could not allocate bootstrap staging' }
scp @awsArgs scripts/aws/admission-gate.sql scripts/aws/admission-gate.sh scripts/aws/admission-response.caddy "${awsHost}:$upload/"
if ($LASTEXITCODE -ne 0) { throw 'Bootstrap upload failed' }
$upload
ssh @awsArgs $awsHost
```

Trên EC2, đặt `stage` và `backup_id` theo hai kết quả vừa nhận. Chọn thời điểm yên tĩnh để cài trigger khi gate còn mở. Các lệnh này giữ Tomcat đang chạy.

```bash
stage=/home/ubuntu/online-exam-gate.REPLACE
backup_id=REPLACE_WITH_VERIFIED_BACKUP_ID
sudo bash -s -- "$stage" "$backup_id" <<'BASH'
  set -euo pipefail
  stage=$1 backup_id=$2
  [[ $stage =~ ^/home/ubuntu/online-exam-gate\.[a-zA-Z0-9]+$ ]]
  [[ $backup_id =~ ^[0-9]{8}T[0-9]{6}Z-[a-f0-9]{32}$ ]]
  exec 9>/var/backups/online-exam/.operation.lock
  flock -n 9
  (cd "/var/backups/online-exam/$backup_id"; test "$(cat schema)" = V15; sha256sum -c --status VERIFIED.sha256)
  test "$(mysql --protocol=socket -BN online_exam_prod -e "SELECT COUNT(*) FROM exam_attempts WHERE status='IN_PROGRESS'")" = 0
  mysql --protocol=socket --database=online_exam_prod < "$stage/admission-gate.sql"
  install -o root -g root -m 700 "$stage/admission-gate.sh" /usr/local/sbin/online-exam-admission-gate
  /usr/local/sbin/online-exam-admission-gate check
  /usr/local/sbin/online-exam-admission-gate open
BASH
```

WAR build sau AWS.1B trả tiếng Việt trực tiếp từ Servlet. Với WAR đang chạy và WAR Mobile đã pin, cài đoạn Caddy sau để chuyển phản hồi 503 của POST lượt thi thành thông báo tiếng Việt. Caddy chỉ đổi cách hiển thị phản hồi. Nó không thực thi gate và không đổi cấu hình proxy, HTTPS hoặc WSS hiện có. [Caddy response interception](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy#intercepting-responses)

```bash
sudo install -o root -g root -m 644 "$stage/admission-response.caddy" /etc/caddy/online-exam-admission.caddy
sudo cp -p /etc/caddy/Caddyfile /etc/caddy/Caddyfile.admission-candidate
sudoedit /etc/caddy/Caddyfile.admission-candidate
```

Trong site Production của bản candidate, dùng mẫu sau cho các dòng reverse proxy đến Tomcat. Giữ nguyên matcher đã có trước upstream. Nếu block đã có, thêm riêng dòng `import`.

```caddyfile
reverse_proxy 127.0.0.1:8080 {
    import /etc/caddy/online-exam-admission.caddy
}
```

Validate candidate trước. Chỉ thực hiện block kích hoạt sau khi có quyền reload cấu hình Caddy. Block lấy cùng deployment lock, đóng gate rồi kiểm tra lại lượt thi để không reload khi còn bài đang thi.

```bash
sudo caddy validate --adapter caddyfile --config /etc/caddy/Caddyfile.admission-candidate
sudo bash <<'BASH'
set -euo pipefail
exec 9>/var/backups/online-exam/.operation.lock
flock -n 9
caddy validate --adapter caddyfile --config /etc/caddy/Caddyfile.admission-candidate
gate=/usr/local/sbin/online-exam-admission-gate
owner="$(date -u +%Y%m%dT%H%M%SZ)-$(tr -d '-' </proc/sys/kernel/random/uuid)"
printf 'bootstrap_gate_owner=%s\n' "$owner"
"$gate" acquire "$owner"
"$gate" held "$owner"
pending=$(mysql --protocol=socket -BN online_exam_prod -e "SELECT COUNT(*) FROM exam_attempts WHERE status='IN_PROGRESS'")
if [[ $pending != 0 ]]; then
    "$gate" release "$owner"
    echo 'Còn lượt thi. Đã mở lại admission và hủy reload.'
    exit 1
fi
cp -p /etc/caddy/Caddyfile.admission-candidate /etc/caddy/Caddyfile.admission-next
mv -T /etc/caddy/Caddyfile.admission-next /etc/caddy/Caddyfile
systemctl reload caddy
curl --fail --silent --show-error --max-time 10 https://dut-online-exam.duckdns.org/online-exam/login -o /dev/null
"$gate" release "$owner"
BASH
```

Nếu reload hoặc HTTPS thất bại, giữ gate đóng, dùng Caddyfile trong backup đã xác minh để phục hồi cấu hình và xác nhận dịch vụ chạy rồi mới dùng lệnh recovery bên dưới. Sau khi bootstrap thành công, chạy lại status và dry-run Mobile. Chỉ gỡ ba tệp đã upload, đúng thư mục staging đã ghi nhận.

## Backup và phục hồi

### AWS.5 · Backup định kỳ

`online-exam-backup.timer` chạy **03:00 giờ Việt Nam mỗi ngày**. `Persistent=true` cho phép chạy bù khi máy bật lại. Service tái sử dụng `write_backup`, lấy cùng deployment lock, kiểm V15 và ghi dump InnoDB nhất quán qua một transaction. Dump dùng `--databases online_exam_admission_ops online_exam_prod` để giữ bảng và trigger Admission Gate. Trong thời gian backup, tránh DDL thủ công. Timer không đóng admission hoặc restart dịch vụ.

**Nghiệm thu 02/12/2026.** Bản tự động `20261202T152042Z-58a1dd519f864c5197db1ffd49585ac3` có manifest hợp lệ, dung lượng 24.233.397 byte. Restore trên MySQL riêng chỉ dùng Unix socket đã xác nhận 41 bảng, trigger và hàng Admission Gate, 16 đề, 49 lượt và 214 đáp án. Ca khóa công khai lỗi giữ cả bản cũ lẫn bản mới đã xác minh.

**Chốt AWS.5 · PASS.** Role `OnlineExamEC2Role` đã upload và tải lại bản `20261202T154450Z-0d4d5dd15a0f4c68a2830527b80623f5` trong `backups/prod/auto/`. Archive mã hóa 24.170.411 byte, S3 metadata báo AES256 và SHA-256 khớp khi tải về máy phục hồi Windows. SHA-256 `07038A91738D8E3F0AAA69B991F9C5DEB7F40ED24CD2523B64A8076DAFE8C5FC`. GPG trên Windows trả `DECRYPTION_OKAY` và `GOODMDC` với đúng khóa. Prefix có một bản, chưa có đối tượng quá hạn để xóa. Timer active và HTTPS 200.

Khóa công khai phục hồi **Online Exam Backup** có fingerprint `2A7BD39C96411705B4B19A21F273C22D48C0AB5F`. Trên máy tin cậy, có thể xuất khóa riêng trực tiếp sang ổ USB đã mã hóa bằng `gpg --armor --output "E:\\online-exam-recovery-private.asc" --export-secret-keys 2A7BD39C96411705B4B19A21F273C22D48C0AB5F`. Đổi ký tự ổ cho đúng thiết bị, nhập passphrase qua Pinentry, cất USB ngoại tuyến và giữ passphrase riêng trong password manager. Không đặt bản xuất trong workspace hoặc thư mục tự đồng bộ. Kiểm tra bản sao bằng cách nhập và giải mã thử trên máy phục hồi tin cậy.

Bản định kỳ nằm tại `/var/backups/online-exam/auto/<id>/` dưới thư mục root 0700 và file 0600. Gồm WAR, dump, manifest `VERIFIED.sha256`, version, `production.env`, Caddy, Tomcat và bundle hook/config bổ sung. Chỉ dọn bản định kỳ đã quá 7 ngày sau khi bản mới được xác minh. Khi bật S3, vòng dọn chỉ bắt đầu sau khi tải lại bản mới và so đúng SHA-256. Bản pre-deploy nằm ngoài cây `auto/`.

```bash
sudo systemctl list-timers online-exam-backup.timer
sudo journalctl -u online-exam-backup.service -n 30 --no-pager
sudo systemctl start online-exam-backup.service
```

**Kích hoạt S3.** Dùng policy JSON `scripts/aws/s3-backup-policy.json` trong IAM → Roles → OnlineExamEC2Role → Add permissions → Create inline policy. Policy chỉ cho list prefix `backups/prod/auto/` và Put/Get/Delete trên prefix đó. Giữ bucket private và giữ quyền media/evidence. Kiểm policy hiệu lực của DEV và bucket policy để chắc rằng DEV không có quyền đọc backup. Dùng GPG trên máy phục hồi tin cậy để tạo khóa mã hóa và giữ private key ở ngoài EC2 (giữ bản sao phục hồi an toàn). Ví dụ tạo khóa bằng `gpg --full-generate-key`, chọn khóa có khả năng mã hóa, rồi xuất **chỉ public key** bằng `gpg --armor --output backup-recipient.asc --export FINGERPRINT`. Qua SCP SSM, chép public key lên đường dẫn tạm trên EC2 rồi chạy:

```bash
sudo install -o root -g root -m 0644 ~/backup-recipient.asc /etc/online-exam/backup-recipient.asc
sudo systemctl start online-exam-backup.service
sudo journalctl -u online-exam-backup.service -n 30 --no-pager
```

Chỉ archive đã mã hóa client-side được upload, có thêm SSE-S3. Dòng `s3_verified=` xác nhận read-back cùng SHA-256. Bản mới nhất được giữ khi dọn bản quá 30 ngày. Nếu bucket bật versioning, dọn của script chỉ áp dụng bản hiện hành; cần kiểm riêng retention của noncurrent versions trong prefix `backups/prod/auto/`. Backup không nhân bản objects câu hỏi, audio hoặc evidence. DB khôi phục được các tham chiếu, còn nội dung phụ thuộc object/version vẫn tồn tại trong bucket.

**Tải và khôi phục.** Dùng profile phục hồi được cấp GetObject cho prefix. Lấy key và SHA-256 trong tên từ dòng `s3_verified`. Với bản nội bộ, bắt đầu trực tiếp bằng kiểm manifest trong thư mục `auto/<id>`.

```bash
aws s3 cp 's3://dut-online-exam-media/backups/prod/auto/REPLACE_FULL_KEY_NAME' backup.tar.gz.gpg --region ap-southeast-1 --profile recovery
printf '%s  backup.tar.gz.gpg\n' REPLACE_SHA256 | sha256sum -c
umask 077
mkdir -m 700 restored
gpg --output restored.tar.gz --decrypt backup.tar.gz.gpg
tar -xzf restored.tar.gz -C restored
(cd restored && sha256sum -c VERIFIED.sha256)
```

Dump chứa tên database Production và `USE` cho cả hai schema. Thử restore **chỉ** vào MySQL cô lập có socket riêng, kiểm `@@datadir` và `@@skip_networking` trước khi nạp bằng `gzip -dc restored/database.sql.gz | mysql --no-defaults --protocol=socket --socket=/duong-dan-scratch/test.sock -u root`. Khi EC2 hỏng, khôi phục thử trước trên máy thay thế, so số hàng, kiểm trigger/DEFINER và tạo lại tài khoản/grants từ nguồn quản trị. User/grant và TLS private key của Caddy không nằm trong dump. Cài WAR đã xác minh cùng cấu hình, kiểm quyền file, S3, HTTPS và gate trước khi chuyển traffic. Nếu snapshot lưu gate đang đóng, đối soát owner trước khi mở bằng quy trình recovery. Backup `auto/` không phải đầu vào trực tiếp của `rollback-aws.ps1`.

### Workbench chỉ đọc qua SSM

Mở `.\scripts\connect-db-aws.ps1`. Trong Workbench dùng **Standard TCP/IP**, host `127.0.0.1`, port `13306` và tài khoản MySQL được phép. Chạy `SELECT 1;`. Nếu chưa có tài khoản, quản trị viên có thể tạo riêng như dưới đây sau khi được phép cấp quyền. Nhập trong phiên quản trị MySQL trên EC2 và lưu mật khẩu sinh ngẫu nhiên vào password manager. Chỉ cấp SELECT từng bảng hoặc view đã được duyệt nếu cần xem dữ liệu. Không cần quyền bổ sung để chạy `SELECT 1`.

```sql
CREATE USER 'exam_workbench_ro'@'127.0.0.1' IDENTIFIED BY RANDOM PASSWORD REQUIRE SSL;
-- Chỉ cấp bảng được phép, ví dụ:
-- GRANT SELECT ON online_exam_prod.exams TO 'exam_workbench_ro'@'127.0.0.1';
```

Bật **Require SSL** trong tab SSL của Workbench. Cổng 3306 trên EC2 giữ loopback. Khi profile hết hạn, chạy `aws login --profile online-exam-ops` và mở lại tunnel.

Backup ở `/var/backups/online-exam/<id>/`, thư mục 0700 và file 0600. Bản sao gồm WAR, `production.env`, Caddyfile, `server.xml` và dump gzip schema ứng dụng. Dump dùng một transaction cho các bảng InnoDB và được kiểm gzip, dấu kết thúc và SHA-256. Tránh thao tác DDL trong lúc dump. Chỉ thư mục có manifest `VERIFIED.sha256` được dùng để rollback. Evidence và schema vận hành nằm ngoài phạm vi dump. Khi phục hồi DB sang instance mới, chuẩn bị schema vận hành bằng SQL bootstrap trước khi cấp quyền mở truy cập. Gate owner của instance cũ nằm trong lịch sử vận hành. [Tham chiếu MySQL mysqldump](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html)

Nếu readiness của WAR mới thất bại, giữ gate, kiểm tra lại lượt thi và thử phục hồi WAR từ backup trước thao tác. Rollback được ghi là `auto-rollback` khi WAR cũ đã qua cùng readiness. Exit khác 0 cho biết lần triển khai yêu cầu không thành công. Rollback do người dùng yêu cầu cũng chụp backup hiện tại trước khi đổi WAR. Cả hai đường dùng schema tương thích đã kiểm, và dữ liệu/config vẫn tại chỗ. Chế độ deploy thông thường giữ nguyên schema.

### Nâng cấp V16 lên V17

Production đã nâng cấp ngày 15/12/2026. **Không chạy lại migration.** Chỉ chạy preflight sau trên máy còn ở V16, với đúng WAR đã nghiệm thu và SHA-256 của WAR đang chạy. Xác minh STS là IAM User `online-exam-ops` trước khi truy cập.

```powershell
.\scripts\status-aws.ps1 -Transport Ssm -AwsProfile online-exam-ops
.\scripts\deploy-aws.ps1 -Transport Ssm -AwsProfile online-exam-ops -MigrateV17 `
    -War 'target/v17-war/online-exam.war' -Sha256 '<SHA-256 V17>' -BaselineSha256 '<SHA-256 V16 đang chạy>'
```

Khi được phép triển khai, thêm `-Apply -ConfirmProduction MIGRATE-V17`. Công cụ kiểm tra checksum SQL, khóa vận hành, đóng gate, kiểm tra lại số lượt đang thi và tạo backup đã xác minh trước DDL. Kiểm tra schema V17, khả năng phục hồi WAR cũ, readiness, HTTPS, SHA-256 WAR và tài nguyên phục vụ thực tế. Sau khi gate mở lại, kiểm tra timer, dịch vụ và đọc thử S3. Đồng bộ helper backup theo mục backup định kỳ, chạy service và kiểm tra nhãn V17, hai bảng mới, cột vị trí, manifest và bản mã hóa trên S3.

**Giới hạn rollback.** WAR V16 đã chạy trên schema V17 trong fixture khi chưa có chính sách mới. Sau khi đã tạo đề tuần tự hoặc cho phép review, WAR V16 không thực thi được chính sách này. Công cụ từ chối quay lại V16. Khi DDL dở dang hoặc readiness thất bại mà không thể quay lại an toàn, giữ gate đóng, đối chiếu từng cấu trúc với SQL đã duyệt và khắc phục bằng bản tương thích V17. Không chạy lại toàn tệp DDL, không xóa bảng, không phục hồi đè dữ liệu phát sinh. Chỉ dùng recovery với đúng owner khi readiness đã đạt.

Đợt triển khai V17 có backup V16 `20261215T154123Z-fbd300bec5c0493fa7efc43c5b72b6c4` và WAR V17 `3ca7e1cfb1ae8eee30da781dfc5f90e6716cfde622ee558f31af35b7818cd212`. Sau khi công bố đề 23, ưu tiên dùng WAR V17 đã xác minh khi cần phục hồi. Xem [quy tắc xem lại và điều hướng](exam-experience-v17.md).

### Nâng cấp V15 lên V16

Dùng WAR V16 đã nghiệm thu, SHA-256 của WAR đó và SHA-256 V15 đang chạy đã xác minh. Chế độ mặc định chỉ đọc. Sau khi đủ điều kiện và được phép áp dụng migration, thêm `-Apply -ConfirmProduction MIGRATE-V16` vào cùng lệnh.

```powershell
.\scripts\deploy-aws.ps1 -Transport Ssm -AwsProfile online-exam-ops -MigrateV16 `
    -War '<WAR V16 đã nghiệm thu>' -Sha256 '<SHA-256 V16>' -BaselineSha256 '<SHA-256 V15 đang chạy>'
```

Công cụ kiểm SHA-256 của SQL V16 đã duyệt, đóng gate, kiểm lại lượt thi và tạo backup đã xác minh dưới cùng deployment lock. MySQL root qua socket áp dụng DDL có timeout. Readiness xác minh schema, WAR và cả các asset phân trang và Audio qua HTTP nội bộ và HTTPS. Nếu DDL thất bại hoặc không xác minh được schema thì giữ gate đóng để kiểm tra. Nếu WAR V16 thất bại, có thể phục hồi riêng WAR V15 khi schema V16 vẫn hợp lệ và chưa có chính sách V16 đang được áp dụng trên đề đã công bố. Dùng `status-aws.ps1` và quy trình recovery bên dưới khi cần. Giữ lại bảng `attempt_audio_plays` cùng dữ liệu của nó khi rollback ứng dụng.

Nếu có `recovery-required` hoặc `gate-release-failed`, xem run ID, `status-aws.ps1` và lịch sử tại `/var/backups/online-exam/history.tsv`. Sau khi lấy lock, mỗi run ghi log riêng quyền 0600 tại `/var/backups/online-exam/run-<id>.log`. Việc khôi phục và ghi lịch sử tiếp tục khi bên đọc SSH đóng luồng output. SIGHUP/TERM sử dụng cùng logic phục hồi. Nếu SSH gián đoạn hoặc bị kill cưỡng bức, kiểm tra lịch sử và gate trước khi chạy lại. Staging có tên `/tmp/online-exam-upload-<uuid>/` và swap workspace có tên `.online-exam-swap.*`. Chỉ dọn đường dẫn đúng run đã kết thúc. Backup được giữ lại.

Nếu gate còn đóng, lấy `owner` do status in ra. Khi WAR hiện tại đúng SHA đã xác minh và khỏe, dùng lệnh đầu để mở gate. Khi WAR hiện tại lỗi, dùng lệnh thứ hai để phục hồi đúng WAR từ backup của run đang giữ gate. Recovery lấy khóa riêng, xác minh owner và schema. Chế độ phục hồi kiểm tra lại lượt thi trước stop và chỉ mở gate sau readiness. Nếu mất kết nối sau khi gate đã đóng, hàng MySQL vẫn giữ owner để đối soát ở lần kết nối sau.

```powershell
.\scripts\recover-admission-aws.ps1 -Owner '<gate-owner>' -Sha256 '<verified-current-sha>' -Apply -ConfirmProduction RECOVER
.\scripts\recover-admission-aws.ps1 -Owner '<gate-owner>' -Sha256 '<verified-backup-war-sha>' -RestoreBackup -Apply -ConfirmProduction RECOVER
```

## VS Code và nghiệm thu cô lập

Ctrl+Shift+B tiếp tục chạy local. Mở **Terminal → Run Task** để chọn **AWS: Status**, **AWS: Deploy Dry Run**, **AWS: Deploy**, **AWS: Backup**, **AWS: Logs**, **AWS: Rollback** hoặc **AWS: DB Tunnel**. Task Deploy dùng artifact Mobile đã pin. Task tác động Production yêu cầu gõ đúng từ xác nhận. Dùng terminal nếu cần đường dự phòng `-Transport Direct`, `-HostKeyAlias` hoặc lệnh build/deploy khác.

`bash scripts/aws/verify-fixture.sh` chạy rehearsal trên filesystem tạm với database, service, health và gate giả lập. Thử hai tiến trình deploy dùng `flock` trên Linux hoặc thư mục khóa nguyên tử trên Git Bash. Production preflight kiểm `flock` thật trên inode ẩn danh trong bộ nhớ. Fixture còn phát SIGHUP thật ở hai điểm để kiểm tra xử lý mất phiên SSH của script.

`scripts/aws/VerifyAdmissionGate.java` dùng bản sao schema `role_test_*` trên MySQL loopback cổng 13367, Tomcat 18085 và Caddy 18445. Apply `admission-gate.sql` vào bản sao, chạy mode `race` trên WAR Mobile, rồi dừng Tomcat cô lập, thay bằng WAR build có phản hồi tiếng Việt và chạy mode `restart`. Fixture giữ đồng thời hai transaction HTTP sau insert để chứng minh lệnh đóng phải đợi cả hai. Test xác nhận các lượt đã được nhận vẫn resume, heartbeat, lưu và nộp bình thường.
