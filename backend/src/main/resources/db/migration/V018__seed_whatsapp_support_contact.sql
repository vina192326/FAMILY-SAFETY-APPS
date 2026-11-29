-- Seed the Owner-provided WhatsApp support contact (India country code included).
INSERT INTO app_settings(setting_key, setting_value, updated_at)
VALUES ('whatsapp_support_number', '917091523681', now())
ON CONFLICT (setting_key) DO NOTHING;
