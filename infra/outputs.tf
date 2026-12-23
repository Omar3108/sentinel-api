output "snapshots_bucket_name" {
  description = "Name of the S3 bucket storing HTML snapshots"
  value       = aws_s3_bucket.snapshots.id
}

output "snapshots_bucket_arn" {
  description = "ARN of the S3 bucket storing HTML snapshots"
  value       = aws_s3_bucket.snapshots.arn
}

output "scan_jobs_queue_url" {
  description = "URL of the primary scan jobs SQS queue"
  value       = aws_sqs_queue.scan_jobs.url
}

output "scan_jobs_dlq_url" {
  description = "URL of the dead-letter SQS queue"
  value       = aws_sqs_queue.scan_jobs_dlq.url
}

output "worker_iam_role_arn" {
  description = "ARN of the least-privilege IAM role for SentinelAPI worker"
  value       = aws_iam_role.sentinel_worker.arn
}
