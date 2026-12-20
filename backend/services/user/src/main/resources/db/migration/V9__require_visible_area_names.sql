-- A blank legacy name cannot be inferred from its code. Keep the key and hide the branch.
UPDATE area
SET status = 'DISABLED', name = CONCAT('待核实-', CONVERT(area_code USING utf8mb4))
WHERE name NOT REGEXP '[^[:space:][:cntrl:][:Cf:]]';

-- Existing placeholders must also satisfy the new constraint on upgrade.
UPDATE area SET status = 'DISABLED' WHERE name LIKE '待核实-%' AND status <> 'DISABLED';

ALTER TABLE area ADD CONSTRAINT ck_area_visible_name CHECK (
    name REGEXP '[^[:space:][:cntrl:][:Cf:]]'
    AND (status = 'DISABLED' OR name NOT LIKE '待核实-%')
);
