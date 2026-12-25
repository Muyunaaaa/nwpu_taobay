# 需求与接口归属

**简体中文** | [English](service-map.en.md)

依据：《网上商城系统--软件需求规格说明书》第 3.3～3.5 节及《网上商城系统--概要设计说明书》第 4.1～4.2 节。角色决定操作范围，接口前缀决定提供服务的模块。下表是开发合同索引，并非上线接口清单；完整路径、方法和字段以逐项核对后的接口定义为准。

| 服务 | 本地端口 | 需求职责 | 设计前缀下的代表路径族 | 边界 |
|---|---:|---|---|---|
| [auth](../backend/services/auth/README.md) | 9101 | 登录、退出、刷新令牌、验证码 | `/mall4cloud_auth`：ua/login、ua/login_out、ua/captcha | 不负责角色授权或消费者注册。 |
| [rbac](../backend/services/rbac/README.md) | 9102 | 角色、菜单、菜单资源、路由和按钮权限 | `/mall4cloud_rbac`：role、menu/route、menu_permission | 员工档案和后台账号由各自服务维护。 |
| [multishop](../backend/services/multishop/README.md) | 9103 | 入驻、店铺信息、店员账号、平台与店铺的热搜及轮播配置 | `/mall4cloud_multishop`：create、m/shop_user、admin/hot_search | 热搜配置不等于商品全文检索。 |
| [user](../backend/services/user/README.md) | 9105 | 注册、个人资料、地区和收货地址 | `/mall4cloud_user`：ua/user/register、user_addr、area/list | 登录由 auth 提供；积分接口待补充设计。 |
| [order](../backend/services/order/README.md) | 9106 | 订单确认、提交、查询、取消及确认收货 | `/mall4cloud_order`：a/order/submit、p/myOrder | 购物车归 product；商家发货和售后接口待补充。 |
| [search](../backend/services/search/README.md) | 9108 | 用户搜索与筛选、管理端的商品检索列表 | `/mall4cloud_search`：ua/search、m/search/page | 只提供查询，不修改商品主数据。 |
| [platform](../backend/services/platform/README.md) | 9112 | 平台后台账号与系统配置 | `/mall4cloud_platform`：sys_user、sys_config | 平台页面上的品牌、店铺、角色操作分别归 product、multishop、rbac。 |
| [payment](../backend/services/payment/README.md) | 9113 | 发起支付、查询支付结果、接收支付通知 | `/mall4cloud_payment`：pay/order、pay/isPay、notice/pay | 订单状态归 order；退款渠道接口待补充。 |
| [product](../backend/services/product/README.md) | 9114 | 商品详情、SPU/SKU、属性、品牌、分类、库存锁定、购物车及金额计算 | `/mall4cloud_product`：a/shop_cart、admin/spu、admin/attr、admin/category | 结算进入确认订单后由 order 负责；商品评价接口待补充。 |
| [biz](../backend/services/biz/README.md) | 9000 | 对象存储、素材上传与文件分组 | `/mall4cloud_biz`：ua/oss、m/attach_file、m/attach_file_group | 只管文件，不负责商品、头像等业务归属。 |

## 一笔交易如何经过不同服务

1. 商家在 product 发布商品，消费者通过 search 检索，再从 product 读取详情。
2. 加入购物车、修改数量和金额计算归 product。确认与提交订单交给 order；order 应保存成交快照。
3. payment 处理支付和异步通知，order 根据支付结果更新订单。通知应支持重复送达。

## 需要补齐的设计

- 退款（3.3.14）：建议 order 负责售后申请，payment 负责渠道退款；待明确状态和幂等键。
- 积分、评价（3.3.17～19）：建议 user 管积分流水，product 管评价，order 校验购买凭证。
- 商家发货（3.4.7）：建议 order 管发货和运单信息；确认收货不等于已有发货接口。
- 优惠券和限时折扣（3.2）：归属与接口待确认，暂不设营销服务。

当前已实现健康检查、静态网关路由、会员注册与密码登录、本人资料查询、商品详情、购物车原价报价和 [SKU 库存锁定](../backend/services/product/README.md#sku-库存锁定product-db)。创建订单时由 order 调用 product 预占库存，支付确认或取消时由 order 通知 product。订单、支付及其调用逻辑、商品检索、消息和服务发现仍待接入。商家与平台的账号、登录和权限范围见各服务 README。
