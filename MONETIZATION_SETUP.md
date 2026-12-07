# Nexora Video monetization rollout

This branch adds the secure Supabase data foundation for monetization. It intentionally does not claim that Nexora is earning yet.

## What's included
- Admin allow-list protected by row-level security.
- Ad event ledger for placement/ad lifecycle analytics. These are diagnostics, not payable revenue.
- Premium subscription records that only a trusted server-side payment webhook may write.
- An owner analytics view for published videos, 30-day views, recorded ad impressions, and active premium subscriptions.
- The existing Android app and current desktop prototype are not overwritten by this migration.

## Required before live ads
1. Create a Google AdMob account and register the Android app.
2. Obtain the production AdMob App ID and ad-unit IDs. Until then, use Google's official test ad units only.
3. Apply the AdMob SDK to Android with consent/privacy handling and test ads. Do not serve production ads until the app and placements comply with AdMob policies.
4. Apply for Google AdSense for the public desktop website. Add the publisher/client ID and approved ad-unit code only after approval. A visual ad placeholder is not an ad and earns nothing.
5. Configure an owner/admin Supabase Auth UUID by editing and executing the commented INSERT at the bottom of the SQL migration.

## Required before paid subscriptions
1. Choose a payment provider supported for the business's country and account type (for example, evaluate Paystack or Stripe availability).
2. Create products/prices in that provider.
3. Deploy a server-side checkout endpoint and a signed webhook (Supabase Edge Function or trusted backend).
4. Store provider secrets only in server-side environment secrets, never in Android, website JavaScript, or Git.
5. The webhook must verify the provider signature and update `nexora_video_premium_subscriptions`. The client is read-only for subscription status.

## Apply the migration
In Supabase Dashboard → SQL Editor, run:
`supabase/nexora_video_monetization.sql`

Run it only after the existing schema and channel-features SQL have been applied. Then add the owner UUID using the commented SQL at the bottom.

## Revenue reporting
AdMob and AdSense are the sources of truth for estimated/finalized ad earnings. The Supabase dashboard counts video views and recorded ad events; it must never label ad-event counts as money. Import verified earnings from the ad network reports/API only after publisher accounts are approved and credentials are configured.

## Privacy and ad safety
- Disclose advertising and analytics in the privacy notice.
- Obtain consent where required; provide age-appropriate protections and avoid behavioural advertising to children.
- Never ask users to click ads, reward invalid clicks, or count forced/fake impressions.
- Rewarded ads must be opt-in and rewards must be granted only after the ad SDK's verified reward callback.
