#!/usr/bin/env bash
# Writes the Apps Script URLs to local.properties from the GitHub secrets, or the defaults below.
# Used by release.yml and daily-check.yml so both always work with the same URLs.
set -euo pipefail

ORDER_URL="${SECRET_ORDER_URL:-https://script.google.com/macros/s/AKfycbxywQSl6c_fb05C1VxClRlIE2n8u2of4CkkSF84E5NrjZImLWlS6XBNObXyBNHKSPnE3g/exec}"
MENU_URL="${SECRET_MENU_URL:-https://script.google.com/macros/s/AKfycbyb4ey0BF43Vuk4g4r4SGs-2NP4HEvNF0kn-pPEhsYtODwXKyp4G7P-1_Zhlmd1LrEB/exec}"
UPDATE_URL="${SECRET_UPDATE_URL:-https://script.google.com/macros/s/AKfycbzsKjmn3n74W2kP1_FC1A93Cao5953VjswyVTPBkCFeiN46PpiMzWcXFY47d1VlQajm/exec}"
cat << EOF > local.properties
google.script.menu.url="$MENU_URL"
google.script.order.url="$ORDER_URL"
google.script.update.url="$UPDATE_URL"
EOF
