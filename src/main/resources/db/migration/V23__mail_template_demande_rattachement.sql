-- Nouveau type de gabarit de mail : DEMANDE_RATTACHEMENT (demande d'acceptation d'un rattachement).
-- La contrainte CHECK du baseline liste les types ; on la remplace par la liste complete. Idempotent.
ALTER TABLE mail_templates DROP CONSTRAINT IF EXISTS mail_templates_type_check;
ALTER TABLE mail_templates ADD CONSTRAINT mail_templates_type_check CHECK (type::text = ANY (ARRAY[
    'BOOKING_CONFIRMATION', 'BOOKING_CANCELLATION', 'TICKET_CREATED', 'TICKET_REPLY', 'INVOICE_SENT',
    'QUOTE_SENT', 'PASSWORD_RESET', 'REGISTRATION_CONFIRMATION', 'DEMANDE_RATTACHEMENT']::text[]));
