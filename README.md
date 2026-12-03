# RTCharging

Anker Prime 160W (A2687) + 250W (A2345) 充电伴侣 — Android 版。

## 核心功能

- **A2687 (160W) BLE 协议层**：帧编解码（FF 09 头、XOR 校验、重组装）、AES-128-GCM 加密、P-256 ECDH 握手阶梯、TLV 编解码、端口遥测解码。
- **A2345 (250W) 云端连接**：Anker 云端认证（邮箱 ECDH+AES 加密、手机验证码）、云 HTTP API、MQTT 3.1.1 客户端（自定义二进制编解码、TLS）、FF09 帧编解码、6 端口遥测解码（C1-C4, A1, A2）。
- **能耗里程账本**：从功率采样对积分，观测式记录（不猜测缺失时段）；小时桶 90 天 → 日桶 2 年 → 月桶；会话/日/周/月/全部五档报告；CSV/JSON 导出；电价估算。
- **实时功率追踪**：端口 V/I/P 实时曲线、滚动历史缓冲。
- **会话管理**：BLE 扫描/连接/握手/轮询/断开/重连；云端认证→设备选择→MQTT→遥测→快照。
- **演示模式**：模拟充电器数据，内存账本，不写盘。

## 项目结构

```
app/src/main/java/com/beitmiy/rtcharging/
├── ble/            A2687 协议层（帧、TLV、加密、握手、遥测解码）
├── a2345/          A2345 协议层（FF09 帧、6 端口遥测、命令构建器）
├── anker/          Anker 云端（认证、区域、云 API、MQTT 客户端、凭据存储）
├── cloudsession/   云端会话引擎（状态机、快照）
├── energy/         能耗账本（日历、历史、存储、服务、导出）
├── session/        BLE 会话引擎（状态机、BLE 传输、快照）
├── demo/           演示模拟器
├── prefs/          用户偏好（preferences.json）
└── ui/             Compose UI（仪表盘、能耗、设备、设置）
```

## 构建

```bash
# 需要 JDK 17、Android SDK (platform-35, build-tools 35.0.0)
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`

> AI生成
