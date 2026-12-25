-- Retain historical keys. The successor areas already exist in the seed data.
UPDATE area SET status = 'DISABLED'
WHERE area_code IN (
    '320611', -- 港闸区 -> 崇川区 (320613)
    '350402', -- 梅列区 -> 三元区 (350404)
    '370634', -- 长岛县 -> 蓬莱区 (370614)
    '442015'  -- 东升镇 -> 小榄镇 (442006)
);

-- Zhongshan townships use six-digit storefront IDs. Keep them stable across renames.
UPDATE area SET name = '民众街道' WHERE area_code = '442017' AND name = '民众镇';
UPDATE area SET name = '南朗街道' WHERE area_code = '442025' AND name = '南朗镇';
