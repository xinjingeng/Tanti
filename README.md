# Tanti · 连板天梯

A股实时涨停复盘天梯、龙虎榜、1分钟异动、打板精选、建仓推荐、卖出诊断与美股走势（支持 Android 原生 App 与 H5 网页部署）。

## 核心功能
- **涨停复盘 · 连板天梯**：实时同步沪深涨停梯队（1~4板超过10只自动折叠），支持板块筛选、历史日期回溯、3列/5列视图与高清复盘长图导出。
- **3 秒实时同步**：首页指数、个股分时/盘口、1分钟异动自动刷新。
- **全市场搜索 & 后3日推演**：支持全 A 股与美股搜索，个股页展示分时/日K、龙虎榜前五席位及当日+后3日预期买卖点推演。
- **策略与风控工具**：打板精选（一进二 / 二进三 / 预期差）、建仓推荐、卖出诊断、每日龙虎榜、1分钟快速升降监控、美股三大指数与科技/中概行情。
- **自定义背景**：支持相册壁纸、渐变主题及卡片毛玻璃透明度调节。

## H5 一键云部署（Render / Zeabur / Railway）
本仓库自带零依赖 Node.js 服务端（`h5/server.js`）与行情代理接口 `/api/proxy`：
1. 在 [Render](https://render.com) / [Zeabur](https://zeabur.com) / [Railway](https://railway.app) 导入本 GitHub 仓库。
2. 启动命令自动识别为 `npm start`（`node h5/server.js`），自动监听环境变量 `PORT`。
3. 部署完成后即可获得永久公网 HTTPS H5 链接。

## 本地运行 H5
```bash
npm start
# 访问 http://localhost:8899
```

## 编译 Android APK
```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

> 免责声明：本应用所有行情与量化筛选结果均基于公开市场数据自动计算，仅供复盘学习参考，不构成任何投资建议。
