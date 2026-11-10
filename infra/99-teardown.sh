#!/usr/bin/env bash
# Deletes everything the other scripts created, in reverse order. Each step asks you to type the resource name.
# Run with DRY_RUN=1 first. The OIDC provider is shared account-wide, so it is NOT deleted.
. "$(dirname "$0")/lib.sh"
need ACCOUNT_ID

if confirm_name "$PROJECT-github-deploy"; then
  run aws iam delete-role-policy --role-name "$PROJECT-github-deploy" --policy-name "$PROJECT-deploy"
  run aws iam delete-role --role-name "$PROJECT-github-deploy"
fi

if [ -n "${CF_DISTRIBUTION_ID:-}" ] && confirm_name "$CF_DISTRIBUTION_ID"; then
  etag="$(aws_read cloudfront get-distribution-config --id "$CF_DISTRIBUTION_ID" --query ETag --output text 2>/dev/null || echo '<etag>')"
  run aws cloudfront get-distribution-config --id "$CF_DISTRIBUTION_ID" --query DistributionConfig --output json
  log "Disable the distribution first (set Enabled=false via update-distribution), wait, then delete:"
  log "  aws cloudfront update-distribution --id $CF_DISTRIBUTION_ID --if-match <etag> --distribution-config file://disabled.json"
  log "  aws cloudfront wait distribution-deployed --id $CF_DISTRIBUTION_ID"
  log "  aws cloudfront delete-distribution --id $CF_DISTRIBUTION_ID --if-match <new-etag>"
  : "$etag"
fi
if confirm_name "$PROJECT-spa-rewrite"; then
  fn_etag="$(aws_read cloudfront describe-function --name "$PROJECT-spa-rewrite" --query ETag --output text 2>/dev/null || echo '<etag>')"
  run aws cloudfront delete-function --name "$PROJECT-spa-rewrite" --if-match "$fn_etag"
fi
if [ -n "${OAC_ID:-}" ] && confirm_name "$PROJECT-oac"; then
  oac_etag="$(aws_read cloudfront get-origin-access-control --id "$OAC_ID" --query ETag --output text 2>/dev/null || echo '<etag>')"
  run aws cloudfront delete-origin-access-control --id "$OAC_ID" --if-match "$oac_etag"
fi
if [ -n "${S3_BUCKET:-}" ] && confirm_name "$S3_BUCKET"; then
  run aws s3 rb "s3://$S3_BUCKET" --force
fi

if [ -n "${EIP_ALLOC_ID:-}" ] && [ -n "${INSTANCE_ID:-}" ] && confirm_name "$INSTANCE_ID"; then
  run aws ec2 terminate-instances --instance-ids "$INSTANCE_ID"
  run aws ec2 wait instance-terminated --instance-ids "$INSTANCE_ID"
  run aws ec2 release-address --allocation-id "$EIP_ALLOC_ID"
fi
if confirm_name "$PROJECT-ec2"; then
  run aws iam remove-role-from-instance-profile --instance-profile-name "$PROJECT-ec2" --role-name "$PROJECT-ec2"
  run aws iam delete-instance-profile --instance-profile-name "$PROJECT-ec2"
  run aws iam detach-role-policy --role-name "$PROJECT-ec2" --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore
  run aws iam delete-role-policy --role-name "$PROJECT-ec2" --policy-name "$PROJECT-app"
  run aws iam delete-role --role-name "$PROJECT-ec2"
fi
if confirm_name "$PROJECT-backend"; then
  run aws ecr delete-repository --repository-name "$PROJECT-backend" --force
fi

if confirm_name "$PROJECT-db"; then
  run aws rds delete-db-instance --db-instance-identifier "$PROJECT-db" --skip-final-snapshot --delete-automated-backups
  run aws rds wait db-instance-deleted --db-instance-identifier "$PROJECT-db"
fi
for sg in "${SG_RDS:-}" "${SG_EC2:-}"; do
  if [ -n "$sg" ] && confirm_name "$sg"; then run aws ec2 delete-security-group --group-id "$sg"; fi
done

if confirm_name "/$PROJECT parameters"; then
  run aws ssm delete-parameters --names "/$PROJECT/jwt-secret" "/$PROJECT/db-password" "/$PROJECT/admin-password" \
    "/$PROJECT/origin-verify" "/$PROJECT/admin-email" "/$PROJECT/db-host" "/$PROJECT/image-tag" "/$PROJECT/image-tag-previous"
fi
if confirm_name "$ADMIN_EMAIL"; then
  run aws sesv2 delete-email-identity --email-identity "$ADMIN_EMAIL"
fi
if confirm_name "$PROJECT-monthly"; then
  run aws budgets delete-budget --account-id "$ACCOUNT_ID" --budget-name "$PROJECT-monthly"
fi
log "Teardown finished. Check the console (EC2, RDS, CloudFront, S3, ECR) for anything left over."
