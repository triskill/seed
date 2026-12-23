# Seed — Google Play beta listing draft

**Not ready to submit.** Owner must approve branding, audience, territories,
contact/support URLs, privacy URL, content rating and declarations. No account
or Play listing has been created. Package is `cz.trety.seed`.

## Proposed app name

Seed

## Proposed short description

Build a local app with an AI coding agent. Experimental ARM64 beta.

## Proposed full description

Seed lets you describe an idea to an AI coding agent and build a local web app on
your Android device. Its bundled Linux/Python runtime runs the generated app
locally, with a built-in app view, chat and terminal.

Choose a supported AI provider and configure your own credentials. AI features
require connectivity and send prompts and relevant task context to that provider.
Provider accounts, model availability and charges depend on the provider. Seed
does not promise free or offline AI generation.

Generated pages can request supported camera, foreground location and sensor
capabilities through explicit native consent. Permissions remain under your
control. Settings include runtime restart/recovery and Restore for replacing
damaged bundled runtime files within documented preservation limits.

This is an experimental beta for supported ARM64 devices. Agents and generated
Python have unrestricted authority within Seed's private runtime and can damage
files or expose credentials. Use noncritical data and test credentials. Restore
is not a backup and cannot recover data already deleted or undo disclosure.
Durable chat/history and broad device acceptance are incomplete.

## Assets and declarations still needed

- Review [proposed icon](graphics/icon.png) and [feature graphic](graphics/feature.png)
  and decide on [matching launcher branding](graphics/README.md). Capture at least
  two genuine release phone screenshots with non-sensitive sample data; none supplied.
- Verified developer identity/contact and public privacy/support URLs.
- Honest content rating, target audience/age and countries. No invented child-safe
  claim; assess AI content and in-app reporting requirements.
- Confirm ads, payments/provider charges, account requirements and any AI-created
  promotional asset declarations. Future paid services are not implemented.
- Device compatibility, storage/install-size guidance and clear beta limitations
  based on actual delivery and testing, not raw AAB bytes.
- Reviewer instructions for provider setup/access that contain no live secret or
  personal data. Arrange test access with the owner if required by Console.
- Licensing notices/source delivery, privacy link within the app, reporting and
  foreground-service declarations before claiming the listing is ready.

## Public beta access

Open testing may require production-access approval first for newer personal
accounts (12 continuously opted-in closed testers for at least 14 days, then an
application). Owner must verify the actual account and Console gates. Do not
promise an immediately public beta based solely on an uploaded bundle.
