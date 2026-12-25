-- Cenling belongs to Kashgar. Caohu is administered directly by Xinjiang.
INSERT INTO area (id, parent_id, area_code, name, area_level)
SELECT 653132, id, '653132', '岑岭县', 3 FROM area WHERE area_code = '653100'
UNION ALL
SELECT 659013, id, '659013', '草湖市', 3 FROM area WHERE area_code = '659000';
