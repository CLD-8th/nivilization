# 감시 Pod
data "aws_iam_policy_document" "watcher" {
  statement {
    sid       = "InvokeSwitch"
    actions   = ["lambda:InvokeFunction"]
    resources = ["arn:aws:lambda:${data.aws_region.current.name}:${data.aws_caller_identity.current.account_id}:function:team05-prod-switch"]
  }
}

resource "aws_iam_role" "watcher" {
  name                 = "team05-prod-pod-switch-watcher"
  assume_role_policy   = data.aws_iam_policy_document.pod_identity_trust.json
  permissions_boundary = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:policy/<permissions_boundary>"
}

resource "aws_iam_role_policy" "watcher" {
  name   = "team05-prod-pod-switch-watcher"
  role   = aws_iam_role.watcher.id
  policy = data.aws_iam_policy_document.watcher.json
}

resource "aws_eks_pod_identity_association" "watcher" {
  cluster_name    = module.eks.cluster_name
  namespace       = "nivilization"
  service_account = "switch-watcher"
  role_arn        = aws_iam_role.watcher.arn
}