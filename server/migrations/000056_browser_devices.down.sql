-- Keep browser identities and their authorization history intact during rollback.
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM devices WHERE device_type = 'WEB') THEN
        RAISE EXCEPTION 'Cannot remove WEB device support while browser identities exist';
    END IF;
END $$;
ALTER TABLE devices DROP CONSTRAINT devices_device_type_check;
ALTER TABLE devices ADD CONSTRAINT devices_device_type_check
    CHECK (device_type IN ('WINDOWS_PC', 'PC_AGENT', 'ANDROID', 'IOS')) NOT VALID;
ALTER TABLE devices VALIDATE CONSTRAINT devices_device_type_check;
