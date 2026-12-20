-- Keep old keys for stored addresses. Only retire explicitly matched aliases within a city.
UPDATE area AS old_area
JOIN area AS canonical ON canonical.parent_id = old_area.parent_id
SET old_area.status = 'DISABLED'
WHERE (old_area.area_code, canonical.area_code) IN (
    ('130390', '130371'), -- 秦皇岛市经济技术开发区
    ('220192', '220171'), -- 长春经济技术开发区
    ('320590', '320571'), -- 苏州工业园区
    ('320591', '320505'), -- 苏州高新区（虎丘区）
    ('340190', '340171'), -- 合肥高新技术产业开发区
    ('340191', '340172'), -- 合肥经济技术开发区
    ('371091', '371072'), -- 威海经济技术开发区
    ('410190', '410172'), -- 郑州高新技术产业开发区
    ('410191', '410171')  -- 郑州经济技术开发区
);

-- Jiayuguan keeps its three towns. Allocate new storefront IDs for its two subdistricts.
INSERT INTO area (id, parent_id, area_code, name, area_level)
SELECT 620296, id, '620296', '雄关街道', 3 FROM area WHERE area_code = '620200'
UNION ALL
SELECT 620297, id, '620297', '钢城街道', 3 FROM area WHERE area_code = '620200';

-- 市辖区 (placeholder), 雄关区, 长城区, 镜铁区
UPDATE area SET status = 'DISABLED'
WHERE area_code IN ('620201', '620290', '620291', '620292');
