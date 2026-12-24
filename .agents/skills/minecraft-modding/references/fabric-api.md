# Fabric API 接入

以下入口以本仓库 26.3 为例。其他版本先核对目标依赖源码、映射和方法签名。

## 入口与事件

在 src/main/resources/fabric.mod.json 的 entrypoints 中用完整类名声明入口。

| 入口 | 实现方法 | 负责内容 |
| --- | --- | --- |
| main | ModInitializer.onInitialize() | 两端共享的类型、编解码器和服务端事件 |
| client | ClientModInitializer.onInitializeClient() | 按键、渲染、客户端接收器 |

使用拆分源码集时把客户端实现放入客户端源码集。先找 Fabric API 对应的回调，在初始化时注册一次。每次世界加载时创建的状态应在对应卸载事件中释放。需要 Mixin 时检查清单引用、注入目标和端侧限制。

## 自定义载荷

1. 定义载荷标识和编解码器。保持字段顺序和类型一致，为可变长度字段设上限。
2. 在公共入口按方向选择 PayloadTypeRegistry.clientboundPlay() 或 serverboundPlay()，先注册载荷类型再绑定接收器。
3. 服务端从连接上下文取得玩家，校验权限、距离、冷却和目标世界。客户端接收后更新展示状态，断线时清空缓存。
4. 测试正常收发、非法输入、重连与版本不匹配。参考 [MYRIAD 注册实现](../../../../src/main/java/com/myriad/network/NetworkSetup.java)。
