module "eks" {
  source  = "terraform-aws-modules/eks/aws"
  version = "~> 21.0"

  # 1. Cluster
  name               = local.cluster_name
  kubernetes_version = var.kubernetes_version

  iam_role_name                 = "${local.name_prefix}-eks-cluster-role"
  iam_role_use_name_prefix      = false
  iam_role_permissions_boundary = local.boundary_arn

  authentication_mode                      = "API"
  enable_cluster_creator_admin_permissions = true

  create_kms_key    = false
  encryption_config = null

  # 2. Network
  vpc_id     = local.net.vpc_id
  subnet_ids = local.net.private_subnet_ids

  endpoint_private_access = true
  endpoint_public_access  = false

  security_group_additional_rules = {
    admin_https = {
      description              = "Admin EC2 to kube-apiserver"
      protocol                 = "tcp"
      from_port                = 443
      to_port                  = 443
      type                     = "ingress"
      source_security_group_id = local.net.admin_sg_id
    }
  }

  node_security_group_additional_rules = {
    admin_app = {
      description              = "Admin EC2 to Pod 8080"
      protocol                 = "tcp"
      from_port                = 8080
      to_port                  = 8080
      type                     = "ingress"
      source_security_group_id = local.net.admin_sg_id
    }
  }

  # 3. Logging
  enabled_log_types           = []
  create_cloudwatch_log_group = false

  enable_irsa = false

  # 4. Add-ons
  addons = {
    vpc-cni = {
      before_compute = true
    }

    eks-pod-identity-agent = {
      before_compute = true
    }

    kube-proxy     = {}
    coredns        = {}
    metrics-server = {}

    aws-ebs-csi-driver = {
      pod_identity_association = [
        {
          role_arn        = aws_iam_role.ebs_csi.arn
          service_account = "ebs-csi-controller-sa"
        }
      ]
    }
  }

  # 5. Access Entry
  access_entries = {
    admin_ec2 = {
      principal_arn = module.admin_ec2.role_arn
      type          = "STANDARD"

      policy_associations = {
        cluster_admin = {
          policy_arn = "arn:aws:eks::aws:cluster-access-policy/AmazonEKSClusterAdminPolicy"

          access_scope = {
            type = "cluster"
          }
        }
      }
    }
  }

  # 6. Managed Node Group
  eks_managed_node_groups = {
    app = {
      name            = "${local.name_prefix}-ng"
      use_name_prefix = false

      ami_type                       = "AL2023_x86_64_STANDARD"
      use_latest_ami_release_version = false
      instance_types                 = [var.node_instance_type]
      capacity_type                  = "ON_DEMAND"

      min_size     = 0
      max_size     = 4
      desired_size = var.node_desired_size

      #single-az 설정 검증기간에 multi-az 설정으로 변경

      subnet_ids = [local.net.private_subnet_ids[0]]


      labels = {
        role = "app"
      }

      iam_role_name                 = "${local.name_prefix}-eks-node-role"
      iam_role_use_name_prefix      = false
      iam_role_permissions_boundary = local.boundary_arn

      tags = local.tags
    }
  }

  tags = local.tags
}