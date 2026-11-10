#!/usr/bin/env bash
# GitHub Actions deploys with short-lived OIDC credentials (no stored AWS keys). The role can only be assumed by
# this repository's main branch, and can only touch this project's resources.
. "$(dirname "$0")/lib.sh"
need ACCOUNT_ID; need ECR_REPO_URI; need INSTANCE_ID; need S3_BUCKET; need CF_DISTRIBUTION_ID; need CF_DOMAIN; need CF_DISTRIBUTION_ARN

PROVIDER_ARN="arn:aws:iam::$ACCOUNT_ID:oidc-provider/token.actions.githubusercontent.com"
if exists iam get-open-id-connect-provider --open-id-connect-provider-arn "$PROVIDER_ARN"; then
  log "OIDC provider exists"
else
  run aws iam create-open-id-connect-provider --url https://token.actions.githubusercontent.com --client-id-list sts.amazonaws.com
fi

cat > "$WORK_DIR/trust.json" <<JSON
{ "Version": "2012-10-17", "Statement": [ { "Effect": "Allow", "Principal": { "Federated": "$PROVIDER_ARN" },
  "Action": "sts:AssumeRoleWithWebIdentity",
  "Condition": { "StringEquals": {
    "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
    "token.actions.githubusercontent.com:sub": "repo:$GITHUB_REPO:ref:refs/heads/main" } } } ] }
JSON
cat > "$WORK_DIR/policy.json" <<JSON
{ "Version": "2012-10-17", "Statement": [
  { "Sid": "EcrLogin", "Effect": "Allow", "Action": "ecr:GetAuthorizationToken", "Resource": "*" },
  { "Sid": "EcrPush", "Effect": "Allow", "Resource": "arn:aws:ecr:$AWS_REGION:$ACCOUNT_ID:repository/$PROJECT-backend",
    "Action": ["ecr:BatchCheckLayerAvailability","ecr:InitiateLayerUpload","ecr:UploadLayerPart","ecr:CompleteLayerUpload","ecr:PutImage","ecr:BatchGetImage"] },
  { "Sid": "RunDeployCommand", "Effect": "Allow", "Action": "ssm:SendCommand",
    "Resource": ["arn:aws:ec2:$AWS_REGION:$ACCOUNT_ID:instance/$INSTANCE_ID", "arn:aws:ssm:$AWS_REGION::document/AWS-RunShellScript"] },
  { "Sid": "ReadCommandResult", "Effect": "Allow", "Action": ["ssm:GetCommandInvocation","ssm:ListCommandInvocations"], "Resource": "*" },
  { "Sid": "ListBucket", "Effect": "Allow", "Action": "s3:ListBucket", "Resource": "arn:aws:s3:::$S3_BUCKET" },
  { "Sid": "WriteSite", "Effect": "Allow", "Action": ["s3:PutObject","s3:DeleteObject"], "Resource": "arn:aws:s3:::$S3_BUCKET/*" },
  { "Sid": "Invalidate", "Effect": "Allow", "Action": "cloudfront:CreateInvalidation", "Resource": "$CF_DISTRIBUTION_ARN" }
] }
JSON
dump "$WORK_DIR/trust.json"
dump "$WORK_DIR/policy.json"
if exists iam get-role --role-name "$PROJECT-github-deploy"; then
  log "role $PROJECT-github-deploy exists; refreshing its policies"
  run aws iam update-assume-role-policy --role-name "$PROJECT-github-deploy" --policy-document "file://$WORK_DIR/trust.json"
else
  run aws iam create-role --role-name "$PROJECT-github-deploy" --assume-role-policy-document "file://$WORK_DIR/trust.json"
fi
run aws iam put-role-policy --role-name "$PROJECT-github-deploy" --policy-name "$PROJECT-deploy" --policy-document "file://$WORK_DIR/policy.json"

log "Set these repository variables (they are not secrets), then merge to main to enable automatic deploys:"
cat >&2 <<VARS
  gh variable set AWS_ROLE_ARN        --repo $GITHUB_REPO --body arn:aws:iam::$ACCOUNT_ID:role/$PROJECT-github-deploy
  gh variable set AWS_REGION          --repo $GITHUB_REPO --body $AWS_REGION
  gh variable set ECR_REPO_URI        --repo $GITHUB_REPO --body $ECR_REPO_URI
  gh variable set EC2_INSTANCE_ID     --repo $GITHUB_REPO --body $INSTANCE_ID
  gh variable set S3_BUCKET           --repo $GITHUB_REPO --body $S3_BUCKET
  gh variable set CF_DISTRIBUTION_ID  --repo $GITHUB_REPO --body $CF_DISTRIBUTION_ID
  gh variable set CF_DOMAIN           --repo $GITHUB_REPO --body $CF_DOMAIN
VARS
