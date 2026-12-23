variable "aws_region" {
  description = "AWS region for SentinelAPI resources"
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Deployment environment name"
  type        = string
  default     = "dev"
}

variable "use_localstack" {
  description = "Target LocalStack ($0 USD local AWS emulation) instead of real AWS"
  type        = bool
  default     = true
}

variable "localstack_endpoint" {
  description = "LocalStack edge endpoint URL"
  type        = string
  default     = "http://localhost:4566"
}

variable "snapshot_bucket_name" {
  description = "S3 bucket name for raw HTML snapshots"
  type        = string
  default     = "sentinel-snapshots-local"
}
