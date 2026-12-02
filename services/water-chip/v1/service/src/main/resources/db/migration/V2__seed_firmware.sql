INSERT INTO firmware (version, compatible_model, deprecated, release_notes) VALUES
    ('FW-AQUA-1.0', 'AQUAPUR_13', FALSE,
     'Initial Aquapur line firmware: charcoal and reverse osmosis purification'),
    ('FW-AQUA-2.0', 'AQUAPUR_13', FALSE,
     'Adds UV and multi-stage purification for the Aquapur line'),
    ('FW-MOLE-1.0', 'MOLE_8', FALSE,
     'Initial Mole line firmware: charcoal and UV purification'),
    ('FW-MOLE-2.0', 'MOLE_8', FALSE,
     'Adds reverse osmosis and multi-stage purification for the Mole line');

INSERT INTO firmware_modes (firmware_id, mode)
SELECT f.id, seed.mode
FROM firmware f
JOIN (
    SELECT 'FW-AQUA-1.0' AS version, 'CHARCOAL' AS mode UNION ALL
    SELECT 'FW-AQUA-1.0', 'REVERSE_OSMOSIS' UNION ALL
    SELECT 'FW-AQUA-2.0', 'CHARCOAL' UNION ALL
    SELECT 'FW-AQUA-2.0', 'REVERSE_OSMOSIS' UNION ALL
    SELECT 'FW-AQUA-2.0', 'UV' UNION ALL
    SELECT 'FW-AQUA-2.0', 'MULTI_STAGE' UNION ALL
    SELECT 'FW-MOLE-1.0', 'CHARCOAL' UNION ALL
    SELECT 'FW-MOLE-1.0', 'UV' UNION ALL
    SELECT 'FW-MOLE-2.0', 'CHARCOAL' UNION ALL
    SELECT 'FW-MOLE-2.0', 'REVERSE_OSMOSIS' UNION ALL
    SELECT 'FW-MOLE-2.0', 'UV' UNION ALL
    SELECT 'FW-MOLE-2.0', 'MULTI_STAGE'
) seed ON seed.version = f.version;
