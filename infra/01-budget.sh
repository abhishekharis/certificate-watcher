#!/usr/bin/env bash
# FIRST resource to create: a $5/month budget that emails an alert at 80% actual and 100% forecast.
. "$(dirname "$0")/lib.sh"
need ACCOUNT_ID

existing="$(aws_read budgets describe-budgets --account-id "$ACCOUNT_ID" --query 'length(Budgets)' --output text 2>/dev/null || echo 0)"
if [ "${existing:-0}" != "0" ] && [ "$existing" != "None" ]; then
  log "this account already has $existing budget(s); not creating another. Check that one covers a monthly cost alert."
  exit 0
fi
cat > "$WORK_DIR/budget.json" <<JSON
{
  "BudgetName": "$PROJECT-monthly",
  "BudgetLimit": { "Amount": "5", "Unit": "USD" },
  "TimeUnit": "MONTHLY",
  "BudgetType": "COST"
}
JSON
cat > "$WORK_DIR/notifications.json" <<JSON
[
  { "Notification": { "NotificationType": "ACTUAL", "ComparisonOperator": "GREATER_THAN", "Threshold": 80, "ThresholdType": "PERCENTAGE" },
    "Subscribers": [ { "SubscriptionType": "EMAIL", "Address": "$BUDGET_EMAIL" } ] },
  { "Notification": { "NotificationType": "FORECASTED", "ComparisonOperator": "GREATER_THAN", "Threshold": 100, "ThresholdType": "PERCENTAGE" },
    "Subscribers": [ { "SubscriptionType": "EMAIL", "Address": "$BUDGET_EMAIL" } ] }
]
JSON
dump "$WORK_DIR/budget.json"
dump "$WORK_DIR/notifications.json"
run aws budgets create-budget --account-id "$ACCOUNT_ID" \
  --budget "file://$WORK_DIR/budget.json" --notifications-with-subscribers "file://$WORK_DIR/notifications.json"
