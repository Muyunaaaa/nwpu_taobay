-- Explicit sibling pairs only. The same short names also occur in unrelated cities.
UPDATE area AS alias_area
JOIN area AS canonical ON canonical.parent_id = alias_area.parent_id
SET alias_area.status = 'DISABLED'
WHERE (alias_area.area_code, canonical.area_code) IN (
    ('131090', '131071'), -- 廊坊经济技术开发区
    ('320890', '320871'), -- 淮安经济技术开发区
    ('321090', '321071'), -- 扬州经济技术开发区
    ('341390', '341372'), -- 宿州经济技术开发区
    ('370190', '370171'), -- 济南高新技术产业开发区
    ('370690', '370672'), -- 烟台经济技术开发区
    ('370890', '370871'), -- 济宁高新技术产业开发区
    ('411690', '411671')  -- 周口临港开发区
);

-- Keep the existing storefront key after the merger into Zhoukou Lingang Development Zone.
UPDATE area SET name = '周口临港开发区'
WHERE area_code = '411671' AND name = '河南周口经济开发区';
