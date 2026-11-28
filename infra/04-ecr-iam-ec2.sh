#!/usr/bin/env bash
# ECR repository, least-privilege instance role, Elastic IP and the EC2 instance (SSM-managed, no SSH, IMDSv2).
. "$(dirname "$0")/lib.sh"
need ACCOUNT_ID; need SG_EC2

ECR_REPO_URI="$ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com/$PROJECT-backend"
if exists ecr describe-repositories --repository-names "$PROJECT-backend"; then
  log "ECR repository $PROJECT-backend exists"
else
  run aws ecr create-repository --repository-name "$PROJECT-backend" --image-scanning-configuration scanOnPush=true
  cat > "$WORK_DIR/lifecycle.json" <<JSON
{ "rules": [ { "rulePriority": 1, "description": "keep the last 10 images",
  "selection": { "tagStatus": "any", "countType": "imageCountMoreThan", "countNumber": 10 }, "action": { "type": "expire" } } ] }
JSON
  run aws ecr put-lifecycle-policy --repository-name "$PROJECT-backend" --lifecycle-policy-text "file://$WORK_DIR/lifecycle.json"
fi
save_state ECR_REPO_URI "$ECR_REPO_URI"

# Instance role: SSM core + exactly what the app needs (parameters under /certwatcher, SES from the verified identity, ECR pull).
cat > "$WORK_DIR/trust.json" <<JSON
{ "Version": "2012-10-17", "Statement": [ { "Effect": "Allow", "Principal": { "Service": "ec2.amazonaws.com" }, "Action": "sts:AssumeRole" } ] }
JSON
cat > "$WORK_DIR/policy.json" <<JSON
{ "Version": "2012-10-17", "Statement": [
  { "Sid": "ReadAppParameters", "Effect": "Allow", "Action": ["ssm:GetParameter", "ssm:GetParameters", "ssm:GetParametersByPath"],
    "Resource": "arn:aws:ssm:$AWS_REGION:$ACCOUNT_ID:parameter/$PROJECT/*" },
  { "Sid": "RecordImageTag", "Effect": "Allow", "Action": "ssm:PutParameter",
    "Resource": ["arn:aws:ssm:$AWS_REGION:$ACCOUNT_ID:parameter/$PROJECT/image-tag", "arn:aws:ssm:$AWS_REGION:$ACCOUNT_ID:parameter/$PROJECT/image-tag-previous"] },
  { "Sid": "SendAlertEmail", "Effect": "Allow", "Action": "ses:SendEmail",
    "Resource": "arn:aws:ses:$AWS_REGION:$ACCOUNT_ID:identity/$ADMIN_EMAIL" },
  { "Sid": "EcrLogin", "Effect": "Allow", "Action": "ecr:GetAuthorizationToken", "Resource": "*" },
  { "Sid": "EcrPull", "Effect": "Allow", "Action": ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"],
    "Resource": "arn:aws:ecr:$AWS_REGION:$ACCOUNT_ID:repository/$PROJECT-backend" }
] }
JSON
dump "$WORK_DIR/policy.json"
if exists iam get-role --role-name "$PROJECT-ec2"; then
  log "IAM role $PROJECT-ec2 exists"
else
  run aws iam create-role --role-name "$PROJECT-ec2" --assume-role-policy-document "file://$WORK_DIR/trust.json"
  run aws iam attach-role-policy --role-name "$PROJECT-ec2" --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore
  run aws iam put-role-policy --role-name "$PROJECT-ec2" --policy-name "$PROJECT-app" --policy-document "file://$WORK_DIR/policy.json"
  run aws iam create-instance-profile --instance-profile-name "$PROJECT-ec2"
  run aws iam add-role-to-instance-profile --instance-profile-name "$PROJECT-ec2" --role-name "$PROJECT-ec2"
  log "waiting for IAM propagation"; if ! dry; then sleep 15; fi
fi

# User data: install Docker and write NON-secret deploy settings. Secrets are never placed in user data.
cat > "$WORK_DIR/user-data.sh" <<UD
#!/bin/bash
set -e
dnf install -y docker
systemctl enable --now docker
mkdir -p /opt/certwatcher /etc/certwatcher
printf 'ECR_REPO_URI=%s\nAWS_REGION=%s\n' '$ECR_REPO_URI' '$AWS_REGION' > /etc/certwatcher/deploy.env
UD

instance_state=""
if [ -n "${INSTANCE_ID:-}" ]; then
  instance_state="$(aws_read ec2 describe-instances --instance-ids "$INSTANCE_ID" --query 'Reservations[0].Instances[0].State.Name' --output text 2>/dev/null || true)"
fi
case "$instance_state" in
  pending|running|stopping|stopped)
  log "instance $INSTANCE_ID exists ($instance_state)"
  ;;
  *)
  AMI_ID="$(aws_read ssm get-parameter --name /aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64 --query Parameter.Value --output text)"
  capture INSTANCE_ID aws ec2 run-instances --image-id "$AMI_ID" --instance-type "$INSTANCE_TYPE" \
    --iam-instance-profile "Name=$PROJECT-ec2" --security-group-ids "$SG_EC2" \
    --metadata-options "HttpTokens=required,HttpPutResponseHopLimit=2,HttpEndpoint=enabled" \
    --user-data "file://$WORK_DIR/user-data.sh" \
    --tag-specifications "ResourceType=instance,Tags=[{Key=Name,Value=$PROJECT}]" \
    --query 'Instances[0].InstanceId' --output text
  save_state INSTANCE_ID "$INSTANCE_ID"
  run aws ec2 wait instance-running --instance-ids "$INSTANCE_ID"
  ;;
esac

if [ -z "${EIP_ALLOC_ID:-}" ]; then
  capture EIP_ALLOC_ID aws ec2 allocate-address --domain vpc \
    --tag-specifications "ResourceType=elastic-ip,Tags=[{Key=Project,Value=$PROJECT}]" --query AllocationId --output text
  save_state EIP_ALLOC_ID "$EIP_ALLOC_ID"
fi
run aws ec2 associate-address --instance-id "$INSTANCE_ID" --allocation-id "$EIP_ALLOC_ID"

# Install the deploy script through SSM once the agent has registered (IMDSv2 needs hop limit 2 for containers: set above).
log "waiting for the SSM agent to register (up to 5 minutes)"
if ! dry; then
  for _ in $(seq 1 30); do
    [ "$(aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$INSTANCE_ID" --query 'length(InstanceInformationList)' --output text)" = 1 ] && break
    sleep 10
  done
fi
B64="$(base64 < "$REPO_ROOT/deploy/run-backend.sh" | tr -d '\n')"
cat > "$WORK_DIR/install.json" <<JSON
{ "commands": [ "echo '$B64' | base64 -d > /opt/certwatcher/run-backend.sh", "chmod 755 /opt/certwatcher/run-backend.sh" ] }
JSON
run aws ssm send-command --instance-ids "$INSTANCE_ID" --document-name AWS-RunShellScript \
  --comment "install deploy script" --parameters "file://$WORK_DIR/install.json"
