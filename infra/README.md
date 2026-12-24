# infra

Nivilization(눈치 전쟁)의 AWS 리소스를 Terraform으로 관리하는 저장소임.

- 루트(`network`, `foundation`, `data`, `eks`, `hybrid` 등)별로 state를 나눔
- 변경은 PR에 plan 요약을 붙여 팀원 1명 이상이 확인한 뒤 apply함 (apply와 destroy는 한 번에 한 사람)
- tfvars, state, 키는 저장소에 올리지 않음

### Infra 저장소 구조
```
project3-team05-nivilization-infra/
├── network/                     # VPC, Subnet, Routing 등 네트워크
├── foundation/                  # 공통 AWS 기반 인프라
├── data/                        # RDS, ElastiCache 등 데이터 자원
├── eks/                         # EKS 및 Node Group 구성
├── hybrid/                      # 온프레미스 연결 및 하이브리드 구성
├── modules/                     # 공통 Terraform 모듈
├── docs/                        # 인프라 설계 및 관련 문서
└── .github/
    └── workflows/               # Terraform 검증 및 배포 관련 워크플로