#!/usr/bin/env bash
# Private S3 bucket (SPA) + CloudFront: default behavior -> S3 (with the SPA rewrite function),
# /api/* and /actuator/health -> EC2 (never cached, all viewer headers forwarded, secret origin header added).
# No distribution-wide error pages: an API 404/401/403 must reach the browser unchanged.
. "$(dirname "$0")/lib.sh"
need ACCOUNT_ID; need INSTANCE_ID

BUCKET="$PROJECT-frontend-$ACCOUNT_ID"
if exists s3api head-bucket --bucket "$BUCKET"; then
  log "bucket $BUCKET exists"
else
  if [ "$AWS_REGION" = us-east-1 ]; then
    run aws s3api create-bucket --bucket "$BUCKET"
  else
    run aws s3api create-bucket --bucket "$BUCKET" --create-bucket-configuration "LocationConstraint=$AWS_REGION"
  fi
fi
run aws s3api put-public-access-block --bucket "$BUCKET" \
  --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
save_state S3_BUCKET "$BUCKET"

capture OAC_ID aws cloudfront create-origin-access-control \
  --origin-access-control-config "Name=$PROJECT-oac,SigningProtocol=sigv4,SigningBehavior=always,OriginAccessControlOriginType=s3" \
  --query OriginAccessControl.Id --output text

capture FN_ETAG aws cloudfront create-function --name "$PROJECT-spa-rewrite" \
  --function-config "Comment=SPA fallback for the S3 origin only,Runtime=cloudfront-js-2.0" \
  --function-code "fileb://$INFRA_DIR/cloudfront/spa-rewrite.js" --query ETag --output text
run aws cloudfront publish-function --name "$PROJECT-spa-rewrite" --if-match "$FN_ETAG"
capture FN_ARN aws cloudfront describe-function --name "$PROJECT-spa-rewrite" --stage LIVE --query FunctionSummary.FunctionMetadata.FunctionARN --output text

# Managed policies are looked up BY NAME rather than by remembered id.
CACHE_OPTIMIZED="$(aws_read cloudfront list-cache-policies --type managed --query "CachePolicyList.Items[?CachePolicy.CachePolicyConfig.Name=='Managed-CachingOptimized'].CachePolicy.Id | [0]" --output text)"
CACHE_DISABLED="$(aws_read cloudfront list-cache-policies --type managed --query "CachePolicyList.Items[?CachePolicy.CachePolicyConfig.Name=='Managed-CachingDisabled'].CachePolicy.Id | [0]" --output text)"
ORIGIN_REQUEST="$(aws_read cloudfront list-origin-request-policies --type managed --query "OriginRequestPolicyList.Items[?OriginRequestPolicy.OriginRequestPolicyConfig.Name=='Managed-AllViewerExceptHostHeader'].OriginRequestPolicy.Id | [0]" --output text)"

capture EC2_DNS aws ec2 describe-instances --instance-ids "$INSTANCE_ID" --query 'Reservations[0].Instances[0].PublicDnsName' --output text

# The config is generated with a placeholder for the origin secret; only the placeholder version is ever shown.
cat > "$WORK_DIR/dist.template.json" <<JSON
{
  "CallerReference": "$PROJECT-$(date +%s)",
  "Comment": "Certificate Watcher",
  "Enabled": true,
  "PriceClass": "PriceClass_100",
  "HttpVersion": "http2and3",
  "Origins": { "Quantity": 2, "Items": [
    { "Id": "s3", "DomainName": "$BUCKET.s3.$AWS_REGION.amazonaws.com", "OriginAccessControlId": "$OAC_ID",
      "S3OriginConfig": { "OriginAccessIdentity": "" } },
    { "Id": "ec2", "DomainName": "$EC2_DNS",
      "CustomOriginConfig": { "HTTPPort": 80, "HTTPSPort": 443, "OriginProtocolPolicy": "http-only" },
      "CustomHeaders": { "Quantity": 1, "Items": [ { "HeaderName": "X-Origin-Verify", "HeaderValue": "__ORIGIN_VERIFY__" } ] } }
  ] },
  "DefaultCacheBehavior": {
    "TargetOriginId": "s3", "ViewerProtocolPolicy": "redirect-to-https", "Compress": true, "CachePolicyId": "$CACHE_OPTIMIZED",
    "AllowedMethods": { "Quantity": 2, "Items": ["GET", "HEAD"] },
    "FunctionAssociations": { "Quantity": 1, "Items": [ { "EventType": "viewer-request", "FunctionARN": "$FN_ARN" } ] }
  },
  "CacheBehaviors": { "Quantity": 2, "Items": [
    { "PathPattern": "/api/*", "TargetOriginId": "ec2", "ViewerProtocolPolicy": "redirect-to-https",
      "CachePolicyId": "$CACHE_DISABLED", "OriginRequestPolicyId": "$ORIGIN_REQUEST",
      "AllowedMethods": { "Quantity": 7, "Items": ["GET","HEAD","OPTIONS","PUT","POST","PATCH","DELETE"], "CachedMethods": { "Quantity": 2, "Items": ["GET","HEAD"] } } },
    { "PathPattern": "/actuator/health", "TargetOriginId": "ec2", "ViewerProtocolPolicy": "redirect-to-https",
      "CachePolicyId": "$CACHE_DISABLED", "OriginRequestPolicyId": "$ORIGIN_REQUEST",
      "AllowedMethods": { "Quantity": 2, "Items": ["GET","HEAD"] } }
  ] }
}
JSON
dump "$WORK_DIR/dist.template.json"
if dry; then
  cp "$WORK_DIR/dist.template.json" "$WORK_DIR/dist.json"
else
  secret="$(aws ssm get-parameter --name "/$PROJECT/origin-verify" --with-decryption --query Parameter.Value --output text)" \
    || die "/$PROJECT/origin-verify is missing: run 02-secrets.sh first"
  # the secret travels in this process's environment only (never in an argument list visible to `ps`)
  ORIGIN_SECRET="$secret" python3 -c 'import os,sys; t=open(sys.argv[1]).read().replace("__ORIGIN_VERIFY__", os.environ["ORIGIN_SECRET"]); open(sys.argv[2],"w").write(t)' \
    "$WORK_DIR/dist.template.json" "$WORK_DIR/dist.json"
  unset secret
fi
capture CF_INFO aws cloudfront create-distribution --distribution-config "file://$WORK_DIR/dist.json" \
  --query '[Distribution.Id,Distribution.DomainName,Distribution.ARN]' --output text
CF_DISTRIBUTION_ID="$(printf '%s' "$CF_INFO" | cut -f1)"; CF_DOMAIN="$(printf '%s' "$CF_INFO" | cut -f2)"; CF_ARN="$(printf '%s' "$CF_INFO" | cut -f3)"
save_state CF_DISTRIBUTION_ID "$CF_DISTRIBUTION_ID"; save_state CF_DOMAIN "$CF_DOMAIN"; save_state CF_DISTRIBUTION_ARN "$CF_ARN"
save_state OAC_ID "$OAC_ID"

cat > "$WORK_DIR/bucket-policy.json" <<JSON
{ "Version": "2012-10-17", "Statement": [ { "Sid": "AllowThisDistributionOnly", "Effect": "Allow",
  "Principal": { "Service": "cloudfront.amazonaws.com" }, "Action": "s3:GetObject", "Resource": "arn:aws:s3:::$BUCKET/*",
  "Condition": { "StringEquals": { "AWS:SourceArn": "$CF_ARN" } } } ] }
JSON
dump "$WORK_DIR/bucket-policy.json"
run aws s3api put-bucket-policy --bucket "$BUCKET" --policy "file://$WORK_DIR/bucket-policy.json"
run aws cloudfront wait distribution-deployed --id "$CF_DISTRIBUTION_ID"
log "site URL: https://$CF_DOMAIN"
