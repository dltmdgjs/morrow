# AWS 개발용 EC2 준비

[`ec2-dev.yaml`](ec2-dev.yaml)은 **시드니(`ap-southeast-2`)의 기존 VPC·공개 서브넷**에 EC2 1대, 보안 그룹, SSM 관리 역할·인스턴스 프로필만 만듭니다. RDS·ALB·NAT Gateway·Elastic IP·S3는 만들지 않습니다. MySQL은 이후 이 서버에서 Docker로 실행하는 구성입니다.

## 만들기 전 확인

- CloudFormation과 VPC·서브넷 모두 시드니 리전을 선택합니다. `SubnetId`는 선택한 `VpcId`에 속하고 인터넷 게이트웨이로 나가는 경로가 있는 **공개 서브넷**이어야 합니다. 네트워크 ACL도 응답 트래픽을 허용해야 합니다.
- 기본값은 `t3.small`(메모리 2 GiB), 암호화된 `gp3` 20 GiB입니다. `t3.micro`도 선택할 수 있지만 서버와 MySQL을 함께 실행하기에는 메모리가 부족할 수 있습니다.
- AWS Free Tier·크레딧 적용 여부와 잔액·만료일을 계정의 Billing 화면에서 확인합니다. **영구 무료 구성이 아닙니다.** EC2·EBS·공인 IPv4·데이터 전송 등은 사용료가 발생할 수 있습니다. CPU 크레딧은 `standard`로 고정해 Unlimited 추가 요금을 피하지만, 크레딧이 부족하면 성능이 제한됩니다. [EC2 무료 사용 조건](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-free-tier-usage.html), [공인 IPv4 요금](https://aws.amazon.com/vpc/pricing/)

## CloudFormation 입력

CloudFormation의 **새 리소스 생성**에서 템플릿을 업로드하고 다음 값을 입력합니다. 업로드·스택 생성은 실제 AWS 리소스 생성이므로 비용 조건을 확인한 뒤 진행합니다.

| 입력 | 값 |
| --- | --- |
| `VpcId` | 기존 VPC |
| `SubnetId` | 같은 VPC의 공개 서브넷 |
| `InstanceType` | 기본 `t3.small` 또는 `t3.micro` |
| `LatestAmiId` | 기본 AWS 공개 SSM 파라미터 유지 |
| `WebIngressCidr` | 기본 `0.0.0.0/0`, 제한 시 접속할 IPv4 CIDR |

IAM 역할 생성 확인란에 동의해야 합니다(`CAPABILITY_IAM`). 역할에는 `AmazonSSMManagedInstanceCore`만 부여합니다. 인바운드는 TCP **80·443만** 열며, 22·3306·8080은 열지 않습니다. `0.0.0.0/0`은 인터넷의 웹 접속과 HTTPS 인증서 발급 시 ACME HTTP-01 확인을 위한 기본값입니다. 접속 범위를 제한하면 외부 인증서 발급이 실패할 수 있습니다. 공인 IPv4와 아웃바운드 인터넷 연결은 SSM·패키지 설치·외부 API 호출에 필요합니다.

스택 출력의 `SessionManagerUrl`로 접속합니다. SSH 키는 만들지 않습니다. UserData는 Docker·Git 설치, Docker 시작, `/opt/morrow` 생성까지만 수행합니다. 저장소 복제·앱 실행·DB 생성·비밀값 설정은 **자동으로 하지 않습니다**. 스택 생성 완료가 앱 실행 준비 완료를 의미하지는 않으므로 SSM 접속 후 초기 설치 결과를 확인합니다.

## 데이터 보존·삭제 주의

루트 EBS는 `DeleteOnTermination: false`입니다. **스택을 삭제하거나 EC2를 종료해도 볼륨은 남고, 보관 비용이 계속 발생합니다.** 사용을 완전히 끝낼 때는 필요한 DB·첨부 자료를 별도로 백업한 뒤 남은 볼륨과 백업의 정리 여부를 직접 확인합니다. 반대로 디스크가 남는 것만으로 자동 백업이나 새 서버 복구가 되는 것은 아닙니다.

AMI·디스크 등 일부 설정 변경은 EC2 교체를 유발할 수 있습니다. 업데이트 전에 변경 세트를 확인하고 데이터를 백업하세요. 중지 후 재시작하면 공인 IP도 바뀔 수 있습니다. [EBS 보존 설정과 교체 조건](https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-properties-ec2-instance-ebs.html), [최신 AL2023 AMI 선택](https://docs.aws.amazon.com/linux/al2023/ug/ec2.html)
