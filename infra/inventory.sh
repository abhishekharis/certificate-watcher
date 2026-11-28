#!/usr/bin/env bash
# Read-only: lists anything this project could still be billing for.
# Exit 0 = nothing billable found; 1 = something billable is left; 2 = could not tell (credentials or a denied call).
# It never reports "clean" when a call failed: only a clear "not found" counts as nothing there.
. "$(dirname "$0")/lib.sh"

if ! aws sts get-caller-identity --query Account --output text >/dev/null 2>&1; then
  echo "ERROR: the AWS credentials are not working, so I cannot tell what exists. This is NOT a clean result." >&2
  exit 2
fi

FOUND=0
UNKNOWN=0
check() { # check <category> <aws args...> : prints the ids found
  local category=$1 out rc=0 err="$WORK_DIR/inventory.err" billable=1; shift
  if [ "${FREE:-}" = 1 ]; then billable=0; fi
  out="$(aws "$@" --output text 2>"$err")" || rc=$?
  if [ "$rc" -ne 0 ]; then
    if grep -qE 'NotFound|does not exist' "$err"; then
      out=""
    else
      printf '%-22s UNKNOWN (%s)\n' "$category:" "$(head -c 120 "$err" | tr '\n' ' ')"
      if [ "$billable" = 1 ]; then UNKNOWN=1; fi
      return 0
    fi
  fi
  out="$(printf '%s' "$out" | tr '\t' ' ' | sed 's/^None$//')"
  if [ -n "$out" ]; then
    printf '%-22s FOUND  %s\n' "$category:" "$out"
    if [ "$billable" = 1 ]; then FOUND=1; fi
  else
    printf '%-22s none\n' "$category:"
  fi
}

check "EC2 instances"    ec2 describe-instances --filters "Name=tag:Name,Values=$PROJECT" Name=instance-state-name,Values=pending,running,stopping,stopped \
                         --query 'Reservations[].Instances[].InstanceId'
check "Elastic IPs"      ec2 describe-addresses --filters "Name=tag:Project,Values=$PROJECT" --query 'Addresses[].AllocationId'
check "RDS instances"    rds describe-db-instances --query "DBInstances[?DBInstanceIdentifier=='$PROJECT-db'].DBInstanceIdentifier"
check "Security groups"  ec2 describe-security-groups --filters "Name=group-name,Values=$PROJECT-*" --query 'SecurityGroups[].GroupId'
check "S3 buckets"       s3api list-buckets --query "Buckets[?starts_with(Name,'$PROJECT-frontend-')].Name"
check "CloudFront"       cloudfront list-distributions --query "DistributionList.Items[?Comment=='Certificate Watcher'].Id"
check "ECR repositories" ecr describe-repositories --repository-names "$PROJECT-backend" --query 'repositories[].repositoryName'

# Not billable, shown for completeness (SSM standard parameters and IAM roles are free):
FREE=1 check "SSM parameters" ssm describe-parameters --parameter-filters "Key=Name,Option=BeginsWith,Values=/$PROJECT/" --query 'Parameters[].Name'
FREE=1 check "IAM roles"      iam list-roles --query "Roles[?starts_with(RoleName,'$PROJECT-')].RoleName"

if [ "$FOUND" -ne 0 ]; then
  echo "Billable or leftover resources exist. Run infra/99-teardown.sh (DRY_RUN=1 first)." >&2
  exit 1
fi
if [ "$UNKNOWN" -ne 0 ]; then
  echo "Some categories could not be checked (see UNKNOWN above). Fix the access problem and run this again." >&2
  exit 2
fi
exit 0
