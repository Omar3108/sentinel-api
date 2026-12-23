# ==============================================================================
# SentinelAPI - AWS Infrastructure as Code (S3 + SQS/DLQ + Least-Privilege IAM)
# ==============================================================================

locals {
  common_tags = {
    Project     = "SentinelAPI"
    Environment = var.environment
    ManagedBy   = "Terraform"
  }
}

# 1. S3 Bucket for raw HTML snapshots (private + versioned)
resource "aws_s3_bucket" "snapshots" {
  bucket        = var.snapshot_bucket_name
  force_destroy = var.environment != "prod"
  tags          = local.common_tags
}

resource "aws_s3_bucket_versioning" "snapshots" {
  bucket = aws_s3_bucket.snapshots.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_public_access_block" "snapshots" {
  bucket                  = aws_s3_bucket.snapshots.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# 2. SQS Dead Letter Queue + Main Scan Jobs Queue
resource "aws_sqs_queue" "scan_jobs_dlq" {
  name                      = "sentinel-${var.environment}-scan-jobs-dlq"
  message_retention_seconds = 1209600 # 14 days
  tags                      = local.common_tags
}

resource "aws_sqs_queue" "scan_jobs" {
  name                       = "sentinel-${var.environment}-scan-jobs"
  visibility_timeout_seconds = 45
  message_retention_seconds  = 345600 # 4 days
  receive_wait_time_seconds  = 10     # Long polling

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.scan_jobs_dlq.arn
    maxReceiveCount     = 3
  })

  tags = local.common_tags
}

# 3. Least-Privilege IAM Role & Policy for SentinelAPI Worker
data "aws_iam_policy_document" "worker_assume_role" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com", "ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "sentinel_worker" {
  name               = "sentinel-${var.environment}-worker-role"
  assume_role_policy = data.aws_iam_policy_document.worker_assume_role.json
  tags               = local.common_tags
}

data "aws_iam_policy_document" "sentinel_least_privilege" {
  statement {
    sid       = "SnapshotsBucketList"
    effect    = "Allow"
    actions   = ["s3:ListBucket", "s3:GetBucketLocation"]
    resources = [aws_s3_bucket.snapshots.arn]
  }

  statement {
    sid       = "SnapshotsObjectReadWrite"
    effect    = "Allow"
    actions   = ["s3:PutObject", "s3:GetObject"]
    resources = ["${aws_s3_bucket.snapshots.arn}/snapshots/*"]
  }

  statement {
    sid    = "ScanJobsQueueConsumeAndPublish"
    effect = "Allow"
    actions = [
      "sqs:SendMessage",
      "sqs:ReceiveMessage",
      "sqs:DeleteMessage",
      "sqs:ChangeMessageVisibility",
      "sqs:GetQueueAttributes"
    ]
    resources = [
      aws_sqs_queue.scan_jobs.arn,
      aws_sqs_queue.scan_jobs_dlq.arn
    ]
  }
}

resource "aws_iam_policy" "sentinel_least_privilege" {
  name        = "sentinel-${var.environment}-worker-policy"
  description = "Least-privilege S3 and SQS permissions for SentinelAPI worker"
  policy      = data.aws_iam_policy_document.sentinel_least_privilege.json
  tags        = local.common_tags
}

resource "aws_iam_role_policy_attachment" "worker_attach" {
  role       = aws_iam_role.sentinel_worker.name
  policy_arn = aws_iam_policy.sentinel_least_privilege.arn
}
