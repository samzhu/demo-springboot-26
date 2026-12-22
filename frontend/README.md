# Dayfold 的本地前端依賴

Spring Boot 直接提供 `src/main/resources/static/` 下的靜態頁面與 `vendor.js`。瀏覽器不需要 CDN。正常的 Gradle 建置、測試和 `bootRun` 不會執行 npm。

要更新或重建 vendor bundle，先安裝 Node.js 和 npm，再從專案根目錄執行下列指令。

```sh
./frontend/refresh-vendor.sh
```

腳本依 `package-lock.json` 執行乾淨安裝，再由 esbuild 產生 `vendor.js` 和 `vendor.js.LEGAL.txt`。建置讀取 esbuild metafile 中實際打包的套件，將各套件附帶的授權檔和 esbuild 擷取的程式碼授權註記一起放進 notices。`@bufbuild/protobuf` npm tarball 未附授權檔，故收錄其對應版本上游 `LICENSE`，以及該 npm 套件內 `varint.js` 的 BSD-3-Clause 授權註記。直接依賴版本固定在 `package.json`，其餘版本固定在 lockfile。Bundle 只匯出頁面使用的 AG-UI `HttpAgent`、A2UI Lit renderer、`MessageProcessor`、Basic Catalog、Lit helpers 和 Zod。

頁面用一個 user message 執行每次 AG-UI run。SDK 會在 HTTP body 帶上 `protocolVersion: "1.0"`。A2UI 建議使用本地 `SuggestionStep` 元件，它將文字當純文字呈現，使用者點選後才呼叫同源 `/api/todos`。
