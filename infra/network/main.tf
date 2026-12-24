resource "aws_vpc" "this" {
  cidr_block           = "10.215.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = "team05-prod-vpc" }
}

resource "aws_subnet" "public_a" {
  vpc_id                  = aws_vpc.this.id
  cidr_block              = "10.215.0.0/24"
  availability_zone       = "ap-northeast-2a"
  map_public_ip_on_launch = true
  tags                    = { Name = "team05-prod-public-a", "kubernetes.io/role/elb" = "1" }
}

resource "aws_subnet" "private_a" {
  vpc_id            = aws_vpc.this.id
  cidr_block        = "10.215.10.0/24"
  availability_zone = "ap-northeast-2a"
  tags              = { Name = "team05-prod-private-a", "kubernetes.io/role/internal-elb" = "1" }
}

resource "aws_subnet" "public_c" {
  vpc_id                  = aws_vpc.this.id
  cidr_block              = "10.215.1.0/24"
  availability_zone       = "ap-northeast-2c"
  map_public_ip_on_launch = true
  tags                    = { Name = "team05-prod-public-c", "kubernetes.io/role/elb" = "1" }
}

resource "aws_subnet" "private_c" {
  vpc_id            = aws_vpc.this.id
  cidr_block        = "10.215.11.0/24"
  availability_zone = "ap-northeast-2c"
  tags              = { Name = "team05-prod-private-c", "kubernetes.io/role/internal-elb" = "1" }
}

resource "aws_subnet" "isolated_a" {
  vpc_id            = aws_vpc.this.id
  cidr_block        = "10.215.20.0/24"
  availability_zone = "ap-northeast-2a"
  tags              = { Name = "team05-prod-isolated-a" }
}

resource "aws_subnet" "isolated_c" {
  vpc_id            = aws_vpc.this.id
  cidr_block        = "10.215.21.0/24"
  availability_zone = "ap-northeast-2c"
  tags              = { Name = "team05-prod-isolated-c" }
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "team05-prod-igw" }
}

# NAT용 Elastic IP
resource "aws_eip" "nat" {
  count  = var.enable_nat ? 1 : 0
  domain = "vpc"

  tags = { Name = "team05-prod-nat-eip" }
}

# NAT Gateway
resource "aws_nat_gateway" "this" {
  count = var.enable_nat ? 1 : 0

  allocation_id = aws_eip.nat[0].id
  subnet_id     = aws_subnet.public_a.id

  depends_on = [aws_internet_gateway.this]

  tags = { Name = "team05-prod-nat" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "team05-prod-rt-public" }
}

resource "aws_route" "public_to_igw" {
  route_table_id         = aws_route_table.public.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.this.id
}

resource "aws_route_table" "private" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "team05-prod-rt-private" }
}

resource "aws_route_table" "isolated" {
  vpc_id = aws_vpc.this.id
  tags   = { Name = "team05-prod-rt-isolated" }
}

# Private Route Table의 NAT 경로
resource "aws_route" "private_to_nat" {
  count = var.enable_nat ? 1 : 0

  route_table_id         = aws_route_table.private.id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.this[0].id
}

resource "aws_route_table_association" "public_a" {
  subnet_id      = aws_subnet.public_a.id
  route_table_id = aws_route_table.public.id
}

resource "aws_route_table_association" "private_a" {
  subnet_id      = aws_subnet.private_a.id
  route_table_id = aws_route_table.private.id
}

resource "aws_route_table_association" "public_c" {
  subnet_id      = aws_subnet.public_c.id
  route_table_id = aws_route_table.public.id
}

resource "aws_route_table_association" "private_c" {
  subnet_id      = aws_subnet.private_c.id
  route_table_id = aws_route_table.private.id
}

resource "aws_route_table_association" "isolated_a" {
  subnet_id      = aws_subnet.isolated_a.id
  route_table_id = aws_route_table.isolated.id
}

resource "aws_route_table_association" "isolated_c" {
  subnet_id      = aws_subnet.isolated_c.id
  route_table_id = aws_route_table.isolated.id
}

# 기존 리소스의 State 주소 이전
moved {
  from = aws_eip.nat
  to   = aws_eip.nat[0]
}

moved {
  from = aws_nat_gateway.this
  to   = aws_nat_gateway.this[0]
}

moved {
  from = aws_route.private_to_nat
  to   = aws_route.private_to_nat[0]
}