#!/usr/bin/env bash
# Security groups and the RDS PostgreSQL instance (private: not publicly accessible, reachable only from the EC2 SG).
. "$(dirname "$0")/lib.sh"

VPC_ID="$(aws_read ec2 describe-vpcs --filters Name=isDefault,Values=true --query 'Vpcs[0].VpcId' --output text)"
PL_ID="$(aws_read ec2 describe-managed-prefix-lists \
  --filters Name=prefix-list-name,Values=com.amazonaws.global.cloudfront.origin-facing \
  --query 'PrefixLists[0].PrefixListId' --output text)"
log "default VPC $VPC_ID, CloudFront origin-facing prefix list $PL_ID"

# EC2 security group: port 80 only from CloudFront's managed prefix list (no SSH; management is via SSM).
if SG_EC2="$(aws_read ec2 describe-security-groups --filters "Name=group-name,Values=$PROJECT-ec2" "Name=vpc-id,Values=$VPC_ID" --query 'SecurityGroups[0].GroupId' --output text 2>/dev/null)" && [ "$SG_EC2" != None ]; then
  log "security group $PROJECT-ec2 exists ($SG_EC2)"
else
  capture SG_EC2 aws ec2 create-security-group --group-name "$PROJECT-ec2" --description "Certificate Watcher backend (CloudFront only)" --vpc-id "$VPC_ID" --query GroupId --output text
  run aws ec2 authorize-security-group-ingress --group-id "$SG_EC2" \
    --ip-permissions "IpProtocol=tcp,FromPort=80,ToPort=80,PrefixListIds=[{PrefixListId=$PL_ID,Description=CloudFront-origin-facing}]"
fi
save_state SG_EC2 "$SG_EC2"

# RDS security group: 5432 only from the EC2 security group.
if SG_RDS="$(aws_read ec2 describe-security-groups --filters "Name=group-name,Values=$PROJECT-rds" "Name=vpc-id,Values=$VPC_ID" --query 'SecurityGroups[0].GroupId' --output text 2>/dev/null)" && [ "$SG_RDS" != None ]; then
  log "security group $PROJECT-rds exists ($SG_RDS)"
else
  capture SG_RDS aws ec2 create-security-group --group-name "$PROJECT-rds" --description "Certificate Watcher database (backend only)" --vpc-id "$VPC_ID" --query GroupId --output text
  run aws ec2 authorize-security-group-ingress --group-id "$SG_RDS" \
    --ip-permissions "IpProtocol=tcp,FromPort=5432,ToPort=5432,UserIdGroupPairs=[{GroupId=$SG_EC2,Description=backend}]"
fi
save_state SG_RDS "$SG_RDS"

if exists rds describe-db-instances --db-instance-identifier "$PROJECT-db"; then
  log "RDS instance $PROJECT-db already exists"
else
  # The master password comes from the SSM parameter made by 02-secrets and goes to RDS through a private file.
  if dry; then
    printf '{"MasterUserPassword":"<from /%s/db-password>"}' "$PROJECT" > "$WORK_DIR/rds.json"
  else
    pw="$(aws ssm get-parameter --name "/$PROJECT/db-password" --with-decryption --query Parameter.Value --output text)" \
      || die "/$PROJECT/db-password is missing: run 02-secrets.sh first"
    printf '{"MasterUserPassword":"%s"}' "$pw" > "$WORK_DIR/rds.json"
    unset pw
  fi
  # Use the newest 16.x that RDS offers (a bare "16" is not always accepted as a full version).
  PG_VERSION="$(aws_read rds describe-db-engine-versions --engine postgres \
    --query "DBEngineVersions[?starts_with(to_string(EngineVersion), '16.')].EngineVersion" --output text 2>/dev/null \
    | tr '\t' '\n' | sort -V | tail -1)" || true
  PG_VERSION="${PG_VERSION:-16}"
  run aws rds create-db-instance --db-instance-identifier "$PROJECT-db" \
    --engine postgres --engine-version "$PG_VERSION" --db-instance-class db.t4g.micro \
    --allocated-storage 20 --storage-type gp3 --storage-encrypted --no-multi-az \
    --master-username "$PROJECT" --db-name "$PROJECT" \
    --vpc-security-group-ids "$SG_RDS" --no-publicly-accessible \
    --backup-retention-period 1 --no-deletion-protection \
    --cli-input-json "file://$WORK_DIR/rds.json"
  run aws rds wait db-instance-available --db-instance-identifier "$PROJECT-db"
fi

capture DB_HOST aws rds describe-db-instances --db-instance-identifier "$PROJECT-db" --query 'DBInstances[0].Endpoint.Address' --output text
run aws ssm put-parameter --name "/$PROJECT/db-host" --type String --value "$DB_HOST" --overwrite
