#!/usr/bin/env bash
# Read-only: lists anything this project could still be billing for. Exit 1 if any billable resource is found.
. "$(dirname "$0")/lib.sh"

FOUND=0
check() { # check <category> <aws args...> : prints the ids found; "None"/empty/errors mean nothing found
  local category=$1 out; shift
  local billable=1; if [ "${FREE:-}" = 1 ]; then billable=0; fi
  out="$(aws "$@" --output text 2>/dev/null || true)"
  out="$(printf '%s' "$out" | tr '\t' ' ' | sed 's/^None$//')"
  if [ -n "$out" ]; then printf '%-22s FOUND  %s\n' "$category:" "$out"; if [ "$billable" = 1 ]; then FOUND=1; fi; else printf '%-22s none\n' "$category:"; fi
}

check "EC2 instances"   ec2 describe-instances --filters "Name=tag:Name,Values=$PROJECT" Name=instance-state-name,Values=pending,running,stopping,stopped \
                        --query 'Reservations[].Instances[].InstanceId'
check "Elastic IPs"     ec2 describe-addresses --filters "Name=tag:Project,Values=$PROJECT" --query 'Addresses[].AllocationId'
check "RDS instances"   rds describe-db-instances --query "DBInstances[?DBInstanceIdentifier=='$PROJECT-db'].DBInstanceIdentifier"
check "Security groups" ec2 describe-security-groups --filters "Name=group-name,Values=$PROJECT-*" --query 'SecurityGroups[].GroupId'
check "S3 buckets"      s3api list-buckets --query "Buckets[?starts_with(Name,'$PROJECT-frontend-')].Name"
check "CloudFront"      cloudfront list-distributions --query "DistributionList.Items[?Comment=='Certificate Watcher'].Id"
check "ECR repositories" ecr describe-repositories --repository-names "$PROJECT-backend" --query 'repositories[].repositoryName'

# Not billable, shown for completeness (SSM standard parameters and IAM roles are free):
FREE=1 check "SSM parameters"  ssm describe-parameters --parameter-filters "Key=Name,Option=BeginsWith,Values=/$PROJECT/" --query 'Parameters[].Name'
FREE=1 check "IAM roles"       iam list-roles --query "Roles[?starts_with(RoleName,'$PROJECT-')].RoleName"

if [ "$FOUND" -ne 0 ]; then
  echo "Billable or leftover resources exist. Run infra/99-teardown.sh (DRY_RUN=1 first)." >&2
fi
exit "$FOUND"
