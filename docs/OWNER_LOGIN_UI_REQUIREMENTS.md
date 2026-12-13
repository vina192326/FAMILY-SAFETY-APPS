# Private Owner access and control requirements

## Concealed entry — not a public feature
- Do not show the words "Login", "Owner", "Owner Dashboard", "Admin", "Master Login", or an Owner-role label anywhere on the public Kids/Parent screens, menus, settings, help text, notifications, or store-facing UI.
- Do not add a visible public Owner button or menu item.
- Owner access is opened only through a private, non-obvious concealed trigger known to the Owner. The trigger reveals a small password box; it must not disclose its purpose or Owner terminology.
- The concealed trigger is privacy-by-design only, not authentication. The backend password/session check remains mandatory.
- The private box asks for Password only. Optional User ID may be supported when configured, but a blank User ID must work when policy allows.
- A successful password check opens the private Owner control area. Invalid credentials always return the same generic error and must not reveal whether a User ID or password was wrong.
- Never place Owner credentials, password hashes, backend secrets or Owner bearer tokens in the APK or repository.

## Owner permissions
- Owner access is permanently FREE and UNLIMITED: no payment, subscription, Permit purchase, renewal, plan expiry, usage quota, or billing interruption may gate Owner login or Owner dashboard access. Enforce this by Owner role on the server, not by a client-side plan label. This Owner exemption must not silently grant paid Parent/Kids Permits or bypass guardian consent / Android OS permissions for child-device data.
- Owner login credential itself has no subscription or duration limit. Owner authentication sessions still expire and require re-authentication as a security measure; that is not a plan expiry.
- Preserve multi-link Kids behavior: one Parent may manage multiple Kids devices, existing valid Parent↔Kids bindings reconnect without repeated OTP, and revoking one binding must not revoke other bindings. Owner access/plan status must not break or reset device bindings.
- Owner has access to all Parent Mode capabilities plus Owner-only management controls.
- Owner can manage the real, server-enforced access policy and plan catalogue, including Free, Unlimited and Lifetime options, with duration units where applicable.
- Owner can manage individual Parent/Kids access, pairing/Permit state, and application settings. Each control must be backed by a working Owner-authorized API and persisted server-side; do not show inert editable controls.
- Parent Mode remains available without a subscription/account login. Parent-to-Kids approval codes are issued only after server-side Permit validation. WhatsApp support must never issue, bypass, or imply approval/Permit.
- WhatsApp support number is Owner-managed, stored on the backend, and editable only from a valid Owner session. Store it with country code; do not hardcode a personal number in the APK.

## Password storage and rotation
- Previously chat-shared password strings are compromised and must not be used.
- Provision fresh BCrypt hashes outside the repository in deployment secret OWNER_PASSWORD_HASHES.
- The backend imports hashes only when the Owner password table is empty.
- Password change is Owner-session-only, requires current password and a new password of at least 12 characters, and revokes all Owner sessions.
- The private dashboard may maintain up to 10 distinct active Owner passwords. Each can be added, individually replaced, or retired after confirmation with an existing active password; at least one active password must remain. Passwords are never displayed after saving.
- Owner session expiry and rate limits remain enforced server-side.

## Acceptance tests
- Public screens and accessibility labels contain no Owner/Login/Admin entry label.
- Concealed trigger opens the password box without revealing its purpose publicly.
- Correct Owner password opens private control area; wrong password and wrong optional User ID have identical error behavior.
- Non-Owner Parent/Kids tokens receive 401 from every private Owner endpoint.
- Owner can save and reload WhatsApp number; Parent clients see only the support contact value/link, not Owner settings controls.
- Owner plan/access changes are persisted and enforced by the backend; Free/Unlimited/Lifetime are not UI-only labels.
- Owner login and Owner dashboard remain FREE/UNLIMITED without payment or subscription expiry; Parent/Kids Permit rules remain separate.
- One Parent can link multiple Kids devices; reconnect does not demand repeated OTP for a still-valid binding, and revoking one Kids binding leaves other bindings intact.
- Approval code/Permit cannot be obtained through WhatsApp support or by bypassing server-side Permit checks.
