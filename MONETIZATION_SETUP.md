# JIKZO Video monetization rollout

This branch adds the secure Supabase data foundation for monetization. It intentionally does not claim that JIKZO is earning yet.

## What's included
- Admin allow-list protected by row-level security.
- Ad event ledger for placement/ad lifecycle analytics. These are diagnostics, not payable revenue.
- Premium subscription records that only a trusted server-side payment webhook may write.
- An owner analytics view for published videos, 30-day views, recorded ad impressions, and active premium subscriptions.
- Creator Partner eligibility rules, applause records, and creator monetization applications.
- Android code now includes a video Applaud action, creator eligibility/progress screen, application submission, and an owner-only application review screen.
- The existing desktop prototype is not overwritten by these database migrations.

## Creator Partner Program requirements
A creator qualifies only after meeting the applause condition AND either audience route:

- **Route A:** at least 1,000 subscribers.
- **Route B:** at least 500 subscribers AND either 1,000,000 total video views OR 1,000,000 unique signed-in viewers.
- **Both routes:** at least 10 different public videos must each receive applause within the rolling previous 30 days.

The migration counts total view events, including anonymous view events. Unique viewers count distinct non-null signed-in viewer IDs. Applause is limited to one applause per viewer per video, and creators cannot applaud their own videos. Only published public videos are eligible.

The SQL adds `nexora_video_my_creator_eligibility()` for the signed-in creator's progress and `nexora_video_apply_for_creator_monetization()` to submit an application after qualification. Applications are pending until an owner/admin reviews them. The Android UI calls the eligibility and application RPCs and uses the applause table. The owner review action is protected by `nexora_video_review_creator_application()`. These new screens still require a successful Android build and end-to-end testing against the migrated Supabase project. No payout ledger, payment integration, or automatic cash payouts are implemented.

## Required before live ads
1. Create a Google AdMob account and register the Android app.
2. Obtain the production AdMob App ID and ad-unit IDs. Until then, use Google's official test ad units only.
3. Apply the AdMob SDK to Android with consent/privacy handling and test ads. Do not serve production ads until the app and placements comply with AdMob policies.
4. Apply for Google AdSense for the public desktop website. Add the publisher/client ID and approved ad-unit code only after approval. A visual ad placeholder is not an ad and earns nothing.
5. Configure an owner/admin Supabase Auth UUID by editing and executing the commented INSERT at the bottom of the monetization SQL migration. The owner review dashboard remains hidden until the signed-in account is allow-listed.

## Required before paid subscriptions
1. Choose a payment provider supported for the business's country and account type (for example, evaluate Paystack or Stripe availability).
2. Create products/prices in that provider.
3. Deploy a server-side checkout endpoint and a signed webhook (Supabase Edge Function or trusted backend).
4. Store provider secrets only in server-side environment secrets, never in Android, website JavaScript, or Git.
5. The webhook must verify the provider signature and update `nexora_video_premium_subscriptions`. The client is read-only for subscription status.

## Apply the migrations
In Supabase Dashboard → SQL Editor, run these in order after the original schema:
1. `supabase/nexora_video_schema.sql`
2. `supabase/nexora_video_channel_features.sql`
3. `supabase/nexora_video_monetization.sql`
4. `supabase/nexora_video_creator_rewards.sql`

Then add the owner UUID using the commented SQL at the bottom of `nexora_video_monetization.sql`.

## Revenue reporting
AdMob and AdSense are the sources of truth for estimated/finalized ad earnings. The Supabase dashboard counts video views and recorded ad events; it must never label ad-event counts as money. Import verified earnings from the ad network reports/API only after publisher accounts are approved and credentials are configured.

Creator applause is an eligibility signal, not money by itself. The current view-based qualification uses recorded database view events; it is not yet protected by a server-side anti-fraud/unique-play verification system. Do not treat the displayed counts as audited payout metrics. Before enabling creator payouts, define and publish the reward pool, calculation, minimum payout threshold, payment schedule, fees, tax handling, fraud review and appeal process. Never promise a fixed cash amount per applause until a funded payout model exists.

## Privacy and ad safety
- Disclose advertising and analytics in the privacy notice.
- Obtain consent where required; provide age-appropriate protections and avoid behavioural advertising to children.
- Never ask users to click ads, reward invalid clicks, or count forced/fake impressions.
- Rewarded ads must be opt-in and rewards must be granted only after the ad SDK's verified reward callback.
