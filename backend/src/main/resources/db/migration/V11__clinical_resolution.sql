-- Allow explicit doctor resolution after session end; no artificial queue token.
CREATE OR REPLACE FUNCTION medqueue.validate_cancellation() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
 PERFORM pg_advisory_xact_lock(73921001);
 IF OLD.status='CONFIRMED' AND NEW.status='CANCELLED' AND NOT EXISTS(SELECT FROM medqueue.queue_entry q WHERE q.appointment_id=OLD.id)
 AND EXISTS(SELECT FROM medqueue.consultation_session s WHERE s.id=OLD.session_id AND s.starts_at+(OLD.slot_no-1)*s.slot_minutes*interval '1 minute'>now()) THEN RETURN NEW; END IF;
 IF OLD.status='CONFIRMED' AND NEW.status IN ('COMPLETED','NO_SHOW') AND EXISTS(SELECT FROM medqueue.queue_entry q WHERE q.appointment_id=OLD.id AND q.state=NEW.status) THEN RETURN NEW; END IF;
 IF OLD.status='CONFIRMED' AND NEW.status='NO_SHOW' AND NOT EXISTS(SELECT FROM medqueue.queue_entry q WHERE q.appointment_id=OLD.id) AND EXISTS(SELECT FROM medqueue.consultation_session s WHERE s.id=OLD.session_id AND s.queue_state='OPEN' AND s.ends_at<=now()) THEN RETURN NEW; END IF;
 RAISE EXCEPTION 'Invalid appointment transition' USING ERRCODE='23514';
END; $$;
CREATE OR REPLACE FUNCTION medqueue.validate_session_close() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.queue_state <> 'OPEN' OR NEW.queue_state <> 'CLOSED' OR (OLD.starts_at <= now() AND OLD.ends_at > now()) THEN
        RAISE EXCEPTION 'Invalid session retirement' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
