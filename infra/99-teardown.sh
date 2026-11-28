#!/usr/bin/env bash
# Deletes everything the other scripts created, in dependency order (CloudFront must be disabled and deployed before it
# can be deleted; security groups can only go after the instance and database are gone). It refuses to run if the AWS
# credentials belong to a different account than the saved state. Failures on already-deleted resources are logged and skipped. ASSUME_YES=1 skips the typed confirmations (used by the automated run; the deletion
# list is exactly what 02-07 created). Run DRY_RUN=1 first. The shared GitHub OIDC provider and your own budget are left alone.
. "$(dirname "$0")/lib.sh"
if ! dry; then assert_account; fi

disable_and_delete_distribution() {
  local id=$1 etag
  if dry; then
    run aws cloudfront get-distribution-config --id "$id" --output json
    soft aws cloudfront update-distribution --id "$id" --if-match "<etag>" --distribution-config "file://$WORK_DIR/disabled.json"
    soft aws cloudfront wait distribution-deployed --id "$id"
    soft aws cloudfront delete-distribution --id "$id" --if-match "<etag>"
    return 0
  fi
  if ! aws cloudfront get-distribution-config --id "$id" --output json > "$WORK_DIR/cf.json" 2>/dev/null; then
    log "distribution $id not found; nothing to delete"; return 0
  fi
  etag="$(python3 -c "import json;print(json.load(open('$WORK_DIR/cf.json'))['ETag'])")"
  python3 -c "import json;d=json.load(open('$WORK_DIR/cf.json'))['DistributionConfig'];d['Enabled']=False;json.dump(d,open('$WORK_DIR/disabled.json','w'))"
  soft aws cloudfront update-distribution --id "$id" --if-match "$etag" --distribution-config "file://$WORK_DIR/disabled.json"
  soft aws cloudfront wait distribution-deployed --id "$id"
  etag="$(aws cloudfront get-distribution --id "$id" --query ETag --output text 2>/dev/null || true)"
  soft aws cloudfront delete-distribution --id "$id" --if-match "$etag"
}

if confirm_name "$PROJECT-github-deploy"; then
  soft aws iam delete-role-policy --role-name "$PROJECT-github-deploy" --policy-name "$PROJECT-deploy"
  soft aws iam delete-role --role-name "$PROJECT-github-deploy"
fi

if [ -n "${CF_DISTRIBUTION_ID:-}" ] && confirm_name "$CF_DISTRIBUTION_ID"; then
  disable_and_delete_distribution "$CF_DISTRIBUTION_ID"
fi
if confirm_name "$PROJECT-spa-rewrite"; then
  fn_etag="$(aws_read cloudfront describe-function --name "$PROJECT-spa-rewrite" --query ETag --output text 2>/dev/null || echo '<etag>')"
  soft aws cloudfront delete-function --name "$PROJECT-spa-rewrite" --if-match "$fn_etag"
fi
if [ -n "${OAC_ID:-}" ] && confirm_name "$PROJECT-oac"; then
  oac_etag="$(aws_read cloudfront get-origin-access-control --id "$OAC_ID" --query ETag --output text 2>/dev/null || echo '<etag>')"
  soft aws cloudfront delete-origin-access-control --id "$OAC_ID" --if-match "$oac_etag"
fi
if [ -n "${S3_BUCKET:-}" ] && confirm_name "$S3_BUCKET"; then
  soft aws s3 rb "s3://$S3_BUCKET" --force
fi

if [ -n "${INSTANCE_ID:-}" ] && confirm_name "$INSTANCE_ID"; then
  soft aws ec2 terminate-instances --instance-ids "$INSTANCE_ID"
  soft aws ec2 wait instance-terminated --instance-ids "$INSTANCE_ID"
fi
if [ -n "${EIP_ALLOC_ID:-}" ] && confirm_name "$EIP_ALLOC_ID"; then
  soft aws ec2 release-address --allocation-id "$EIP_ALLOC_ID"
fi
if confirm_name "$PROJECT-ec2"; then
  soft aws iam remove-role-from-instance-profile --instance-profile-name "$PROJECT-ec2" --role-name "$PROJECT-ec2"
  soft aws iam delete-instance-profile --instance-profile-name "$PROJECT-ec2"
  soft aws iam detach-role-policy --role-name "$PROJECT-ec2" --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore
  soft aws iam delete-role-policy --role-name "$PROJECT-ec2" --policy-name "$PROJECT-app"
  soft aws iam delete-role --role-name "$PROJECT-ec2"
fi
if confirm_name "$PROJECT-backend"; then
  soft aws ecr delete-repository --repository-name "$PROJECT-backend" --force
fi

if confirm_name "$PROJECT-db"; then
  soft aws rds delete-db-instance --db-instance-identifier "$PROJECT-db" --skip-final-snapshot --delete-automated-backups
  soft aws rds wait db-instance-deleted --db-instance-identifier "$PROJECT-db"
fi
delete_sg() { # network interfaces linger briefly after the database goes, so retry while the group is "in use"
  local sg=$1 n
  if dry; then soft aws ec2 delete-security-group --group-id "$sg"; return 0; fi
  for n in 1 2 3 4 5 6; do
    show + aws ec2 delete-security-group --group-id "$sg"
    if aws ec2 delete-security-group --group-id "$sg" 2>"$WORK_DIR/sg.err"; then return 0; fi
    grep -q DependencyViolation "$WORK_DIR/sg.err" || { log "could not delete $sg: $(head -c 200 "$WORK_DIR/sg.err")"; return 0; }
    log "security group $sg is still in use; retrying in 10 seconds"
    sleep 10
  done
  log "gave up deleting security group $sg"
}
for sg in "${SG_RDS:-}" "${SG_EC2:-}"; do
  if [ -n "$sg" ] && confirm_name "$sg"; then delete_sg "$sg"; fi
done

if confirm_name "/$PROJECT parameters"; then
  soft aws ssm delete-parameters --names "/$PROJECT/jwt-secret" "/$PROJECT/db-password" "/$PROJECT/admin-password" \
    "/$PROJECT/origin-verify" "/$PROJECT/admin-email" "/$PROJECT/db-host" "/$PROJECT/image-tag" "/$PROJECT/image-tag-previous"
fi
# only if 06-ses.sh created the identity: a pre-existing verified address may be used for other things
if [ -n "${SES_CREATED:-}" ] && confirm_name "$ADMIN_EMAIL"; then
  soft aws sesv2 delete-email-identity --email-identity "$ADMIN_EMAIL"
fi
if dry; then
  log "Dry run finished. A real run ends by running infra/inventory.sh and exits with its result."
  exit 0
fi
reset_state
log "Teardown finished. Checking what is left:"
status=0
"$INFRA_DIR/inventory.sh" || status=$?
exit "$status"
