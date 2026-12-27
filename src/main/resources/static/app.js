import {
  A2uiLitElement,
  Catalog,
  HttpAgent,
  LitElement,
  MessageProcessor,
  basicCatalog,
  css,
  html,
  svg,
  z,
} from "./vendor.js";

const HERO_SCENES = [
  ["concert", /演唱會|演唱会|音樂節|音乐节|音樂祭|音乐祭|聽團|听团|看演出|\bconcerts?\b|\bgigs?\b|\bfestivals?\b|\blive music\b/],
  ["holiday", /放假|休假|度假|渡假|假期|連假|连假|\bholidays?\b|\bvacations?\b|\bgetaways?\b|\bstaycations?\b/],
  ["travel", /旅行|旅遊|旅游|旅程|出遊|出游|觀光|观光|\btravels?\b|\btrips?\b|\bitinerar(?:y|ies)\b|\bflights?\b/],
];

function updateHeroScene(event) {
  const field = event.type === "submit" ? event.target.querySelector("#task-prompt, #new-todo") : event.target;
  if (!(field instanceof HTMLTextAreaElement || field instanceof HTMLInputElement) ||
      !["task-prompt", "new-todo"].includes(field.id) || (event.type === "input" && event.isComposing)) return;
  const text = field.value.normalize("NFKC").toLowerCase();
  const scene = HERO_SCENES.find(([, pattern]) => pattern.test(text))?.[0] || "default";
  document.querySelector(".hero")?.setAttribute("data-scene", scene);
}

document.addEventListener("input", updateHeroScene);
document.addEventListener("compositionend", updateHeroScene);
document.addEventListener("submit", updateHeroScene);

const BASIC_CATALOG_ID =
  "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json";
const SUGGESTION_CATALOG_ID = "urn:dayfold:todo:v1";
const WEATHER_SURFACE_ID = "weather";
const WEATHER_FIELDS = ["city", "condition", "temperature", "humidity", "windSpeed", "time", "source"];
const TASK_SURFACE_ID = "assistant";
const TASK_STEP_IDS = ["step1", "step2", "step3"];
const MAX_ACTIVITY_RECORDS = 20;
const MAX_ACTIVITY_TEXT = 6_000;
const MAX_TASK_LENGTH = 2_000;
const TASK_HINT = "任務內容可以修改，拆解後可將步驟加入待辦。";
const PROVIDERS = {
  ollama: "Ollama",
  anthropic: "Anthropic",
  openai: "OpenAI",
  "google-genai": "Google GenAI",
};
const CLOUD_PROVIDERS = Object.keys(PROVIDERS).filter((id) => id !== "ollama");
const CUSTOM_MODEL = "__custom__";

// Ollama 省略標籤時使用 latest。比對時忽略大小寫，送出時保留伺服器提供的完整名稱。
function modelKey(name) {
  return name.toLowerCase().replace(/:latest$/, "");
}

const EVENT_LABELS = {
  RUN_STARTED: "助理開始執行",
  STEP_STARTED: "步驟開始",
  STEP_FINISHED: "步驟完成",
  TEXT_MESSAGE_START: "文字訊息開始",
  TEXT_MESSAGE_CONTENT: "收到一段文字",
  TEXT_MESSAGE_END: "文字訊息結束",
  ACTIVITY_SNAPSHOT: "更新 A2UI 卡片",
  RUN_FINISHED: "助理執行完成",
  RUN_ERROR: "助理執行錯誤",
};
const STEP_LABELS = {
  generateTasks: "整理任務建議",
  mockTasks: "準備模擬建議",
  fetchWeather: "查詢天氣資料",
};

const SuggestionApi = {
  name: "SuggestionStep",
  schema: z.object({ title: z.string(), stepId: z.string().optional() }),
};
class SuggestionStepElement extends A2uiLitElement {
  api = SuggestionApi;
  static properties = { selected: { state: true } };
  static styles = css`
    :host {
      display: block;
    }
    .step {
      display: flex;
      align-items: center;
      gap: 10px;
      min-height: 48px;
      padding: 10px 12px;
      border: 1px solid transparent;
      border-bottom-color: #e8edf5;
      border-radius: 8px;
      cursor: pointer;
    }
    .step:last-child {
      border-bottom: 0;
    }
    .step:last-child:has(input:checked) {
      border-bottom: 1px solid #dce6fb;
    }
    .step:has(input:checked) {
      border-color: #dce6fb;
      background: #f5f8ff;
    }
    .step:has(input:focus-visible) {
      outline: 2px solid #6786d6;
      outline-offset: 2px;
    }
    .title {
      min-width: 0;
      flex: 1;
      color: #28354c;
      font: 500 14px/1.45 system-ui;
      overflow-wrap: anywhere;
    }
    input {
      width: 19px;
      height: 19px;
      flex: none;
      margin: 0;
      accent-color: #3159c9;
      cursor: pointer;
    }
  `;
  constructor() {
    super();
    this.selected = false;
  }
  render() {
    const title = this.controller.props.title;
    const stepId = this.controller.props.stepId || this.context.componentModel.id;
    return html`<label class="step">
      <span class="title">${title}</span>
      <input type="checkbox" .checked=${this.selected}
        @change=${(event) => this.change(event, stepId)} />
    </label>`;
  }
  change(event, stepId) {
    this.selected = event.currentTarget.checked;
    this.context.dispatchAction({
      event: { name: "set_suggestion_selected", context: { stepId, selected: this.selected } },
    });
  }
}
const suggestionCatalog = new Catalog(SUGGESTION_CATALOG_ID, "1.0", [
  {
    ...SuggestionApi,
    tagName: "dayfold-suggestion-step",
    element: SuggestionStepElement,
  },
]);

class DayfoldApp extends LitElement {
  static properties = {
    todos: { state: true },
    loading: { state: true },
    todoBusy: { state: true },
    agentBusy: { state: true },
    tab: { state: true },
    prompt: { state: true },
    promptLengthError: { state: true },
    modelMenu: { state: true },
    provider: { state: true },
    ollamaUrl: { state: true },
    ollamaModel: { state: true },
    customModel: { state: true },
    installedModels: { state: true },
    loadingModels: { state: true },
    modelHint: { state: true },
    city: { state: true },
    assistantStatus: { state: true },
    answer: { state: true },
    todoError: { state: true },
    assistantError: { state: true },
    events: { state: true },
    eventCount: { state: true },
    runSteps: { state: true },
    runElapsed: { state: true },
    recordOpen: { state: true },
    result: { state: true },
    suggestions: { state: true },
    selectedCount: { state: true },
    confirmationBusy: { state: true },
    taskRunReady: { state: true },
    activityRecords: { state: true },
    localActions: { state: true },
    editing: { state: true },
    editTitle: { state: true },
  };
  createRenderRoot() {
    return this;
  }
  constructor() {
    super();
    this.todos = [];
    this.loading = true;
    this.todosLoaded = false;
    this.todoBusy = false;
    this.agentBusy = false;
    this.tab = "task";
    this.prompt = "安排台南旅行";
    this.promptLengthError = false;
    this.provider = "ollama";
    this.ollamaUrl = "";
    this.ollamaModel = "";
    this.customModel = "";
    this.installedModels = null;
    this.loadingModels = false;
    this.modelHint = "";
    this.city = "臺北";
    this.assistantStatus = TASK_HINT;
    this.answer = "";
    this.todoError = "";
    this.assistantError = "";
    this.events = [];
    this.eventCount = 0;
    this.runSteps = [];
    this.runElapsed = 0;
    this.recordOpen = false;
    this.result = null;
    this.suggestions = [];
    this.selectedCount = 0;
    this.confirmationBusy = false;
    this.taskRunReady = false;
    this.activityRecords = [];
    this.componentTree = [];
    this.localActions = [];
    this.suggestionOutcomes = new Map();
    this.editing = null;
    this.editTitle = "";
    this.threadId = crypto.randomUUID();
    this.setupProcessor();
  }
  setupProcessor() {
    this.processor?.dispose();
    // Catalog 限定可建立的 A2UI 元件種類，新 surface 建立後交給 Lit 元件呈現。
    this.processor = new MessageProcessor(
      [basicCatalog, suggestionCatalog],
      (action) => this.handleA2uiAction(action),
    );
    this.processor.onSurfaceCreated((surface) => {
      const target = this.renderRoot.querySelector("#assistant-surface");
      if (!target) return;
      const element = document.createElement("a2ui-surface");
      element.surface = surface;
      target.replaceChildren(element);
    });
  }
  weatherValues(data) {
    if (!data || typeof data !== "object" || Array.isArray(data)) {
      throw new Error("天氣資料格式不完整");
    }
    return structuredClone(data);
  }
  readWeatherValues() {
    const models = this.processor.getRendererDataModel("1.0");
    return this.weatherValues(models?.surfaces?.[WEATHER_SURFACE_ID]?.weather);
  }
  resolveBoundTexts(components, model) {
    return components.map((component) => {
      if (component.component !== "Text" || typeof component.text?.["@path"] !== "string") return component;
      const value = component.text["@path"].split("/").slice(1).reduce((current, key) => {
        const decoded = key.replaceAll("~1", "/").replaceAll("~0", "~");
        return current && typeof current === "object" ? current[decoded] : undefined;
      }, model);
      if (value === undefined || value === null) throw new Error("天氣元件資料路徑沒有值");
      const displayValue = component.id === "weatherTime" && typeof value === "string"
        ? value.replace(/(\d{4}-\d{2}-\d{2})T(?=\d{2}:\d{2})/, "$1 ")
        : String(value);
      return { ...component, text: displayValue };
    });
  }
  processWeatherOperations(operations) {
    let components;
    let foundData = false;
    for (const operation of operations) {
      if (operation.createSurface?.surfaceId === WEATHER_SURFACE_ID) {
        const createSurface = operation.createSurface.sendDataModel === true
          ? operation.createSurface
          : { ...operation.createSurface, sendDataModel: true };
        this.processor.processMessages({ ...operation, createSurface });
      } else if (operation.updateComponents?.surfaceId === WEATHER_SURFACE_ID) {
        components = operation.updateComponents.components;
      } else if (operation.updateDataModel?.surfaceId === WEATHER_SURFACE_ID) {
        this.processor.processMessages(operation);
        foundData = true;
      } else {
        this.processor.processMessages(operation);
      }
    }

    if (!foundData) throw new Error("缺少天氣資料更新");
    const appliedValues = this.readWeatherValues();
    components ??= this.weatherComponents;
    if (!components) throw new Error("缺少天氣元件結構");
    this.processor.processMessages({ version: "1.0", updateComponents: {
      surfaceId: WEATHER_SURFACE_ID,
      components: this.resolveBoundTexts(structuredClone(components), this.processor.getRendererDataModel("1.0")?.surfaces?.[WEATHER_SURFACE_ID]),
    } });
    this.weatherComponents = structuredClone(components);
    this.weatherData = appliedValues;
    this.weatherSurfaceReady = true;
    this.weatherReceived = true;
    const record = this.safeActivity(operations);
    this.activityRecords = [...this.activityRecords, record].slice(-MAX_ACTIVITY_RECORDS);
    this.componentTree = record.tree;
  }
  safeActivity(operations) {
    const safe = operations.map((operation) => {
      const versioned = { version: operation.version };
      if (operation.createSurface) return { ...versioned, createSurface: { surfaceId: operation.createSurface.surfaceId, catalogId: operation.createSurface.catalogId, sendDataModel: operation.createSurface.sendDataModel === true } };
      if (operation.updateDataModel) {
        const update = operation.updateDataModel;
        let value = "[省略]";
        if (update.surfaceId === TASK_SURFACE_ID && /^\/selected\/step[1-3]$/.test(update.path) && typeof update.value === "boolean") value = update.value;
        if (update.surfaceId === WEATHER_SURFACE_ID && update.path === "/weather" && update.value && typeof update.value === "object") {
          value = Object.fromEntries(WEATHER_FIELDS.filter((key) => typeof update.value[key] === "string").map((key) => [key, update.value[key].slice(0, 120)]));
        }
        return { ...versioned, updateDataModel: { surfaceId: update.surfaceId, path: update.path, value } };
      }
      if (operation.updateComponents) return { ...versioned, updateComponents: {
        surfaceId: operation.updateComponents.surfaceId,
        components: (operation.updateComponents.components || []).map((component) => ({
          id: component.id,
          component: component.component,
          ...(component["@catalogId"] ? { "@catalogId": component["@catalogId"] } : {}),
          ...(typeof component.title === "string" ? { title: component.title.slice(0, 200) } : {}),
          ...(Array.isArray(component.children) ? { children: component.children.slice(0, 20) } : {}),
          ...(component.text?.["@path"] ? { text: { "@path": String(component.text["@path"]).slice(0, 120) } } : {}),
          ...(typeof component.text === "string" ? { text: component.text.slice(0, 200) } : {}),
        })),
      } };
      return { ...versioned, operation: "[略過不支援的紀錄]" };
    });
    const tree = safe.findLast((operation) => operation.updateComponents)?.updateComponents.components || this.componentTree;
    const text = JSON.stringify(safe, null, 2);
    return { text: text.slice(0, MAX_ACTIVITY_TEXT), truncated: text.length > MAX_ACTIVITY_TEXT, tree };
  }
  processTaskOperations(operations) {
    const record = this.safeActivity(operations);
    this.activityRecords = [...this.activityRecords, record].slice(-MAX_ACTIVITY_RECORDS);
    const normalized = operations.map((operation) => {
      if (operation.createSurface?.surfaceId === TASK_SURFACE_ID) {
        return { ...operation, createSurface: { ...operation.createSurface, sendDataModel: true } };
      }
      if (operation.updateComponents?.surfaceId === TASK_SURFACE_ID) {
        const components = operation.updateComponents.components.map((component) => {
          if (component["@catalogId"] !== SUGGESTION_CATALOG_ID || component.component !== "SuggestionStep") return component;
          if (!TASK_STEP_IDS.includes(component.id) || typeof component.title !== "string" || !component.title.trim() || component.title.length > 200) {
            throw new Error("建議格式不正確");
          }
          return { ...component, stepId: component.id };
        });
        return { ...operation, updateComponents: { ...operation.updateComponents, components } };
      }
      return operation;
    });
    for (const operation of normalized) this.processor.processMessages(operation);
    if (normalized.some((operation) => operation.createSurface?.surfaceId === TASK_SURFACE_ID)) {
      this.processor.processMessages({ version: "1.0", updateDataModel: {
        surfaceId: TASK_SURFACE_ID,
        path: "/selected",
        value: Object.fromEntries(TASK_STEP_IDS.map((id) => [id, false])),
      } });
    }
    const updated = normalized.findLast((operation) => operation.updateComponents?.surfaceId === TASK_SURFACE_ID);
    if (!updated) throw new Error("缺少任務建議元件");
    this.suggestions = updated.updateComponents.components
      .filter((component) => component["@catalogId"] === SUGGESTION_CATALOG_ID && component.component === "SuggestionStep")
      .map((component) => ({ id: component.id, title: component.title }));
    this.componentTree = record.tree;
    this.syncSelectedCount();
  }
  taskDataModel() {
    return this.processor.getRendererDataModel("1.0")?.surfaces?.[TASK_SURFACE_ID] || {};
  }
  syncSelectedCount() {
    const selected = this.taskDataModel().selected || {};
    for (const element of this.querySelectorAll("dayfold-suggestion-step")) {
      const id = element.context?.componentModel?.id;
      if (TASK_STEP_IDS.includes(id)) element.selected = selected[id] === true;
    }
    this.selectedCount = this.suggestions.filter((item) => selected[item.id] === true).length;
  }
  selectedItems() {
    const selected = this.taskDataModel().selected || {};
    return this.suggestions.filter((item) => selected[item.id] === true);
  }
  sendableSelectedItems() {
    return this.selectedItems().filter((item) => !["added", "unknown", "sending"].includes(this.suggestionOutcomes.get(item.id)));
  }
  async confirmSuggestions() {
    if (!this.taskRunReady || this.agentBusy || this.confirmationBusy || this.tab !== "task") return;
    const runId = this.activeRunId;
    const items = this.sendableSelectedItems();
    if (!items.length) return;
    this.confirmationBusy = true;
    this.assistantError = "";
    const action = { name: "confirm_selected", count: items.length, elapsed: performance.now() - (this.runStartedAt || performance.now()) };
    this.localActions = [...this.localActions, action].slice(-30);
    try {
      for (const item of items) {
        if (this.activeRunId !== runId || this.tab !== "task") return;
        const known = this.suggestionOutcomes.get(item.id);
        if (known === "added" || known === "unknown") continue;
        this.suggestionOutcomes.set(item.id, "sending");
        this.requestUpdate();
        try {
          const todo = await this.api("/api/todos", {
            method: "POST",
            body: JSON.stringify({ title: item.title, completed: false }),
          });
          if (this.activeRunId !== runId || this.tab !== "task") return;
          this.todos = [...this.todos, todo];
          this.suggestionOutcomes.set(item.id, "added");
        } catch (error) {
          if (error.status >= 400 && error.status < 500) {
            this.suggestionOutcomes.set(item.id, "failed");
            this.assistantError = `「${item.title}」新增失敗，可重試。`;
            continue;
          }
          try {
            const current = await this.api("/api/todos");
            if (this.activeRunId !== runId || this.tab !== "task") return;
            this.todos = current;
            this.suggestionOutcomes.set(item.id, "unknown");
            this.assistantError = `「${item.title}」結果待確認，已更新待辦清單並避免重送。`;
          } catch {
            this.suggestionOutcomes.set(item.id, "unknown");
            this.assistantError = `「${item.title}」結果待確認，已避免重送，請先核對待辦清單。`;
          }
        }
      }
    } finally {
      this.confirmationBusy = false;
      this.requestUpdate();
    }
  }
  connectedCallback() {
    super.connectedCallback();
    document.querySelector("#today-date").textContent =
      new Intl.DateTimeFormat("zh-TW", {
        weekday: "long",
        month: "long",
        day: "numeric",
        timeZone: "Asia/Taipei",
      }).format(new Date());
    this.loadTodos();
    this.loadModelMenu();
  }
  disconnectedCallback() {
    this.clearRunTimer();
    this.processor?.dispose();
    super.disconnectedCallback();
  }
  clearRunTimer() {
    if (this.runTimer) clearInterval(this.runTimer);
    this.runTimer = null;
  }
  elapsedLabel(milliseconds) {
    if (milliseconds < 1000) return `${Math.round(Math.max(0, milliseconds))} 毫秒`;
    const seconds = Math.floor(Math.max(0, milliseconds) / 1000);
    return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
  }
  async api(path, options = {}) {
    const response = await fetch(path, {
      ...options,
      headers: {
        "Content-Type": "application/json",
        ...(options.headers || {}),
      },
    });
    if (!response.ok) {
      let detail = `請求失敗（${response.status}）`;
      try {
        const body = await response.json();
        detail = body.detail || body.message || detail;
      } catch {}
      const error = new Error(detail);
      error.status = response.status;
      throw error;
    }
    return response.status === 204 ? null : response.json();
  }
  async loadTodos() {
    this.loading = true;
    try {
      this.todos = await this.api("/api/todos");
      this.todosLoaded = true;
      this.todoError = "";
    } catch (e) {
      this.todoError = `待辦清單載入失敗：${e.message}`;
    } finally {
      this.loading = false;
    }
  }
  async addTodo(title) {
    const clean = title.trim();
    if (!clean || !this.todosLoaded || this.todoBusy) return false;
    this.todoBusy = true;
    try {
      const todo = await this.api("/api/todos", {
        method: "POST",
        body: JSON.stringify({ title: clean, completed: false }),
      });
      this.todos = [...this.todos, todo];
      this.todoError = "";
      return true;
    } catch (e) {
      this.todoError = `新增失敗：${e.message}`;
      return false;
    } finally {
      this.todoBusy = false;
    }
  }
  async handleA2uiAction(action) {
    // A2UI 內容描述畫面，只有明確登記的 action 才能觸發本地寫入。
    if (action.name !== "set_suggestion_selected") return;
    const { stepId, selected } = action.context || {};
    if (!TASK_STEP_IDS.includes(stepId) || typeof selected !== "boolean" || !this.suggestions.some((item) => item.id === stepId)) return;
    this.processor.processMessages({ version: "1.0", updateDataModel: {
      surfaceId: TASK_SURFACE_ID, path: `/selected/${stepId}`, value: selected,
    } });
    this.syncSelectedCount();
    this.localActions = [...this.localActions, {
      name: "set_suggestion_selected", stepId, selected,
      elapsed: performance.now() - (this.runStartedAt || performance.now()),
    }].slice(-30);
  }
  async saveTodo(todo, title, completed, failureMessage) {
    if (this.todoBusy) return false;
    this.todoBusy = true;
    try {
      const updated = await this.api(`/api/todos/${todo.id}`, {
        method: "PUT",
        body: JSON.stringify({ title, completed }),
      });
      this.todos = this.todos.map((item) =>
        item.id === updated.id ? updated : item,
      );
      if (this.editing === todo.id) this.editing = null;
      this.todoError = "";
      return true;
    } catch (e) {
      this.todoError = `${failureMessage}：${e.message}`;
      return false;
    } finally {
      this.todoBusy = false;
    }
  }
  toggleTodo(todo) {
    return this.saveTodo(todo, todo.title, !todo.completed, "更新失敗");
  }
  async removeTodo(todo) {
    if (this.todoBusy) return;
    this.todoBusy = true;
    try {
      await this.api(`/api/todos/${todo.id}`, { method: "DELETE" });
      this.todos = this.todos.filter((item) => item.id !== todo.id);
      this.todoError = "";
    } catch (e) {
      this.todoError = `刪除失敗：${e.message}`;
    } finally {
      this.todoBusy = false;
    }
  }
  startRename(todo) {
    this.editing = todo.id;
    this.editTitle = todo.title;
  }
  async renameTodo(todo) {
    const title = this.editTitle.trim();
    if (title) await this.saveTodo(todo, title, todo.completed, "重新命名失敗");
  }
  async loadModelMenu() {
    try {
      // 此端點只傳回可選模型，不會自動呼叫 Ollama 或任何雲端服務。
      this.modelMenu = await this.api("/api/agent/models");
      this.ollamaUrl = this.modelMenu.ollamaUrl ?? "";
      this.ollamaModel = this.modelMenu.models.ollama?.[0] ?? "";
    } catch {
      this.assistantError = "無法載入模型選項，請重新整理頁面。";
    }
  }
  get ollamaBaseUrl() {
    return this.ollamaUrl.trim().replace(/\/$/, "");
  }
  async loadInstalledModels() {
    const url = this.querySelector("#ollama-url");
    if (!url.reportValidity() || this.loadingModels) return;
    this.loadingModels = true;
    this.modelHint = "";
    try {
      const params = new URLSearchParams({ url: this.ollamaBaseUrl });
      const names = await this.api(`/api/agent/ollama/models?${params}`);
      this.installedModels = new Map(names.map((name) => [modelKey(name), name]));
      this.ollamaModel = this.installedModels.get(modelKey(this.ollamaModel)) ?? this.ollamaModel;
      this.modelHint = names.length ? `已查到 ${this.installedModels.size} 個模型，灰字表示未安裝。` : "伺服器尚未安裝模型。";
    } catch {
      this.installedModels = null;
      this.modelHint = "無法查詢模型，請確認服務已啟動，且後端允許這個位址。";
    } finally {
      this.loadingModels = false;
    }
  }
  get missingModel() {
    return this.provider === "ollama" && this.ollamaModel !== CUSTOM_MODEL &&
      this.installedModels !== null && !this.installedModels.has(modelKey(this.ollamaModel));
  }
  changeProvider(event) {
    // 三家雲端各有獨立的密碼欄位，金鑰不進入 Lit 狀態。
    for (const field of this.querySelectorAll(".provider-key")) field.value = "";
    this.provider = event.target.value;
    this.assistantError = "";
  }
  async runAgent(content, forwardedProps, apiKey) {
    if (this.agentBusy || this.confirmationBusy) return;
    const weatherRun = forwardedProps?.mode === "weather";
    const reuseWeatherSurface = weatherRun && this.weatherSurfaceReady === true;
    this.activeRunMode = weatherRun ? "weather" : "task";
    this.weatherReceived = false;
    this.agentBusy = true;
    this.assistantError = "";
    this.answer = "";
    this.events = [];
    this.eventCount = 0;
    this.runSteps = [];
    this.runElapsed = 0;
    this.recordOpen = true;
    this.activityRecords = [];
    this.localActions = [];
    if (!weatherRun) {
      this.suggestions = [];
      this.selectedCount = 0;
      this.taskRunReady = false;
      this.componentTree = [];
      this.suggestionOutcomes = new Map();
    }
    this.clearRunTimer();
    const runId = crypto.randomUUID();
    this.activeRunId = runId;
    this.receivedText = false;
    this.runStartedAt = performance.now();
    this.runTimer = setInterval(() => {
      if (this.activeRunId !== runId) return this.clearRunTimer();
      const now = performance.now();
      this.runElapsed = now - this.runStartedAt;
      this.runSteps = this.runSteps.map((step) => step.state === "running"
        ? { ...step, elapsed: now - step.startedAt }
        : step);
    }, 1000);
    this.result = reuseWeatherSurface ? { mode: "weather" } : null;
    this.runFailed = false;
    if (!reuseWeatherSurface) {
      this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
      this.setupProcessor();
      if (!weatherRun) {
        this.weatherSurfaceReady = false;
        this.weatherData = null;
        this.weatherComponents = null;
      }
    }
    this.assistantStatus = this.tab === "weather" ? "正在查詢天氣…" : "正在拆解任務…";
    // 每次執行綁定自己的 ID，忽略舊 run 遲到的事件，避免覆蓋目前畫面。
    const agent = new HttpAgent({
      url: "/api/agent",
      threadId: this.threadId,
      initialMessages: [{ role: "user", id: crypto.randomUUID(), content }],
      headers: { Accept: "text/event-stream", ...(apiKey ? { "X-API-Key": apiKey } : {}) },
    });
    try {
      const runProps = weatherRun
        ? { ...forwardedProps, ...(reuseWeatherSurface ? { weatherSurfaceReady: true } : {}) }
        : forwardedProps;
      const input = runProps ? { runId, forwardedProps: runProps } : { runId };
      await agent.runAgent(
        input,
        {
          onEvent: ({ event }) => {
            if (this.activeRunId === runId) this.receiveAgentEvent(event);
          },
          onRunFailed: () => {
            if (this.activeRunId === runId && !this.runFailed) {
              this.failAgent("助理連線中斷，請稍後再試。");
            }
          },
        },
      );
      if (this.runFailed) return;
      if (weatherRun && !this.weatherReceived) {
        this.failAgent("天氣更新未完成，仍顯示上次成功的資料。");
        return;
      }
      if (!this.result) {
        throw new Error("串流提前結束，未收到 RUN_FINISHED");
      }
    } catch {
      if (this.activeRunId === runId && !this.runFailed) {
        this.failAgent("助理連線中斷，請稍後再試。");
      }
    } finally {
      if (this.activeRunId === runId) this.agentBusy = false;
    }
  }
  failAgent(message) {
    this.clearRunTimer();
    const now = performance.now();
    if (this.runStartedAt !== undefined) this.runElapsed = now - this.runStartedAt;
    this.runSteps = this.runSteps.map((step) => step.state === "running"
      ? { ...step, state: "failed", elapsed: now - step.startedAt }
      : step);
    const keepingWeather = this.activeRunMode === "weather" && this.weatherSurfaceReady && this.weatherData;
    const keepingTasks = this.activeRunMode === "task" && this.suggestions.length > 0;
    if (keepingWeather) {
      try {
        this.processor.processMessages({
          version: "1.0",
          updateDataModel: { surfaceId: WEATHER_SURFACE_ID, path: "/weather", value: this.weatherData },
        });
        this.processor.processMessages({
          version: "1.0",
          updateComponents: {
            surfaceId: WEATHER_SURFACE_ID,
            components: this.resolveBoundTexts(structuredClone(this.weatherComponents), { weather: this.weatherData }),
          },
        });
      } catch {}
    }
    this.runFailed = true;
    this.recordOpen = false;
    this.assistantError = keepingWeather
      ? `天氣更新失敗，仍顯示 ${this.weatherData.city} 上次成功的資料。`
      : message;
    this.assistantStatus = keepingWeather ? "天氣更新失敗，保留上次資料" : "執行失敗";
    this.answer = "";
    if (!keepingWeather && !keepingTasks) this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
  }
  receiveAgentEvent(event) {
    const elapsed = performance.now() - (this.runStartedAt ?? performance.now());
    this.events = [...this.events, { type: event.type, elapsed }].slice(-120);
    this.eventCount += 1;
    if (this.runFailed) return;
    if (event.type === "RUN_STARTED") {
      this.assistantStatus = this.tab === "weather" ? "正在查詢天氣…" : "正在準備任務…";
    }
    if (event.type === "STEP_STARTED") {
      const stepName = typeof event.stepName === "string" ? event.stepName : "";
      this.runSteps = [...this.runSteps, {
        name: stepName,
        state: "running",
        startedAt: performance.now(),
        elapsed: 0,
      }];
      this.assistantStatus = stepName === "generateTasks"
        ? "正在等待模型回應…"
        : STEP_LABELS[stepName] || (stepName ? `正在執行步驟：${stepName}` : "正在執行未命名步驟");
    }
    if (event.type === "STEP_FINISHED") {
      const stepName = typeof event.stepName === "string" ? event.stepName : "";
      const index = this.runSteps.findLastIndex((step) => step.name === stepName && step.state === "running");
      if (index >= 0) {
        const completed = [...this.runSteps];
        completed[index] = { ...completed[index], state: "done", elapsed: performance.now() - completed[index].startedAt };
        this.runSteps = completed;
      }
      this.assistantStatus = STEP_LABELS[stepName] ? `${STEP_LABELS[stepName]}完成` : (stepName ? `步驟「${stepName}」完成` : "未命名步驟完成");
    }
    if (event.type === "TEXT_MESSAGE_CONTENT" && typeof event.delta === "string" && event.delta.length > 0) {
      if (!this.receivedText) {
        this.receivedText = true;
        this.assistantStatus = "正在接收回覆…";
      }
      // delta 只包含新增片段，需串接後才是完整訊息。
      this.answer += event.delta;
    }
    if (
      event.type === "ACTIVITY_SNAPSHOT" &&
      event.activityType === "a2ui-surface"
    ) {
      // 文字 delta 是給人看的內容，snapshot 才是交給 A2UI renderer 的畫面資料。
      const ops = event.content?.a2ui_operations || [];
      try {
        if (this.activeRunMode === "weather") this.processWeatherOperations(ops);
        else this.processTaskOperations(ops);
        this.answer = "";
      } catch {
        this.failAgent("助理畫面無法顯示，請重試。");
      }
    }
    if (event.type === "RUN_ERROR") {
      this.failAgent(event.message || "助理無法完成這次請求，請稍後再試。");
    }
    if (event.type === "RUN_FINISHED") {
      if (this.activeRunMode === "weather" && !this.weatherReceived) {
        this.failAgent("天氣更新未完成，仍顯示上次成功的資料。");
        return;
      }
      this.clearRunTimer();
      this.recordOpen = false;
      this.runElapsed = performance.now() - this.runStartedAt;
      this.runSteps = this.runSteps.map((step) => step.state === "running"
        ? { ...step, state: "unpaired", elapsed: performance.now() - step.startedAt }
        : step);
      this.result = event.result ?? {};
      if (this.activeRunMode === "task") this.taskRunReady = true;
      if (this.result.mode === "mock") {
        this.assistantStatus = "模擬結果 · 未呼叫模型";
      } else {
        this.assistantStatus = this.tab === "weather" ? "天氣資料已更新" : `${PROVIDERS[this.result.mode]} · 整理完成`;
      }
    }
  }
  get canSubmitTask() {
    if (!this.modelMenu || this.agentBusy || this.confirmationBusy || this.loadingModels || this.missingModel) return false;
    if (this.provider === "ollama" && this.ollamaModel === CUSTOM_MODEL && !this.customModel.trim()) return false;
    const length = this.prompt.trim().length;
    return length > 0;
  }
  submitTask(event) {
    event.preventDefault();
    const task = this.prompt.trim();
    if (task.length > MAX_TASK_LENGTH) {
      this.promptLengthError = true;
      this.querySelector("#task-prompt")?.focus();
      return;
    }
    if (!this.canSubmitTask) return;
    this.promptLengthError = false;
    if (this.modelMenu.mock) return this.runAgent(task);
    const provider = this.provider;
    const fields = event.currentTarget.elements;
    const selected = fields.namedItem(`model-${provider}`).value;
    const model = selected === CUSTOM_MODEL ? this.customModel.trim() : selected;
    if (selected === CUSTOM_MODEL && !/^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,199}$/.test(model)) {
      this.assistantError = "模型 ID 請以英文字母或數字開頭，名稱中可用 . _ : / -，不可含空白。";
      return;
    }
    const props = { mode: "task", provider, model };
    if (provider === "ollama") {
      this.runAgent(task, { ...props, ollamaUrl: this.ollamaBaseUrl });
      return;
    }
    const field = fields.namedItem(`key-${provider}`);
    const key = field.value.trim();
    field.value = "";
    if (!/^[!-~]+$/.test(key) || key.includes(",")) {
      this.assistantError = "請輸入有效的 API Key。";
      return;
    }
    this.runAgent(task, props, key);
  }
  onTaskKeydown(event) {
    // 保留 Shift+Enter 換行，也讓中文輸入法先完成選字。
    if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      event.currentTarget.form.requestSubmit();
    }
  }
  async onAssistantTabKeydown(event) {
    if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key)) return;
    event.preventDefault();
    const next = event.key === "Home" ? "task" : event.key === "End" ? "weather" : this.tab === "task" ? "weather" : "task";
    this.selectTab(next);
    await this.updateComplete;
    this.querySelector(`#assistant-tab-${next}`)?.focus();
  }
  submitWeather(event) {
    event.preventDefault();
    const city = String(
      new FormData(event.currentTarget).get("city") || "臺北",
    );
    this.city = city;
    const props = this.weatherSurfaceReady ? { mode: "weather", weatherSurfaceReady: true } : { mode: "weather" };
    this.runAgent(city, props);
  }
  async submitTodo(event) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const saved = await this.addTodo(String(data.get("title") || ""));
    if (saved) {
      await this.updateComplete;
      const field = this.renderRoot.querySelector("#new-todo");
      if (field) {
        field.value = "";
        field.focus({ preventScroll: true });
      }
    }
  }
  selectTab(tab) {
    if (this.agentBusy || this.confirmationBusy || this.tab === tab) return;
    this.activeRunId = null;
    this.clearRunTimer();
    this.tab = tab;
    this.assistantError = "";
    this.answer = "";
    this.result = null;
    this.events = [];
    this.eventCount = 0;
    this.runSteps = [];
    this.runElapsed = 0;
    this.recordOpen = false;
    this.assistantStatus = tab === "weather" ? "選擇城市後查詢" : TASK_HINT;
    this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
    this.weatherSurfaceReady = false;
    this.weatherData = null;
    this.weatherComponents = null;
    this.suggestions = [];
    this.selectedCount = 0;
    this.taskRunReady = false;
    this.activityRecords = [];
    this.localActions = [];
    this.suggestionOutcomes = new Map();
    this.componentTree = [];
  }
  icon(name) {
    const paths = {
      check: svg`<path d="m5 12 4 4L19 6" />`,
      plus: svg`<path d="M12 5v14M5 12h14" />`,
      edit: svg`<path d="m15 5 4 4M4 20l4-.8L19 8a2.1 2.1 0 0 0-3-3L5 16z" />`,
      trash: svg`<path
        d="M4 7h16M10 11v6m4-6v6M6 7l1 13h10l1-13M9 7V4h6v3"
      />`,
    };
    return svg`<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${paths[name]}</svg>`;
  }
  renderTodo(todo) {
    const editing = this.editing === todo.id;
    return html`<li class="todo-row ${todo.completed ? "is-done" : ""}">
      <button
        class="todo-check"
        type="button"
        aria-label=${todo.completed ? "標為未完成" : "標為完成"}
        ?disabled=${this.todoBusy}
        @click=${() => this.toggleTodo(todo)}
      >
        ${todo.completed ? this.icon("check") : ""}</button
      >${
        editing
          ? html`<form
              class="rename-form"
              @submit=${(e) => {
                e.preventDefault();
                this.renameTodo(todo);
              }}
            >
              <input
                aria-label="待辦名稱"
                maxlength="200"
                .value=${this.editTitle}
                @input=${(e) => (this.editTitle = e.target.value)}
              /><button class="text-action" ?disabled=${this.todoBusy}>
                儲存</button
              ><button
                class="text-action quiet"
                type="button"
                @click=${() => (this.editing = null)}
              >
                取消
              </button>
            </form>`
          : html`<span class="todo-title">${todo.title}</span>
              <div class="todo-actions">
                <button
                  class="icon-button"
                  type="button"
                  aria-label=${`重新命名 ${todo.title}`}
                  @click=${() => this.startRename(todo)}
                >
                  ${this.icon("edit")}</button
                ><button
                  class="icon-button danger"
                  type="button"
                  aria-label=${`刪除 ${todo.title}`}
                  ?disabled=${this.todoBusy}
                  @click=${() => this.removeTodo(todo)}
                >
                  ${this.icon("trash")}
                </button>
              </div>`
      }
    </li>`;
  }
  renderTodoPanel(done, active) {
    return html`<section class="todos-panel" aria-labelledby="todos-heading">
            <div class="panel-heading">
              <h2 id="todos-heading">待辦清單</h2>
              <span class="count-pill">${active} 件待完成</span>
            </div>
            <form class="add-form" @submit=${this.submitTodo}>
              <label class="sr-only" for="new-todo">新增一件待辦</label
              ><input
                id="new-todo"
                name="title"
                maxlength="200"
                placeholder="接下來要做什麼？"
                autocomplete="off"
                required
                ?disabled=${this.todoBusy}
              /><button
                type="submit"
                aria-label="新增待辦"
                ?disabled=${this.todoBusy}
              >
                ${this.icon("plus")}<span>新增</span>
              </button>
            </form>
            ${this.todoError ? html`<p class="error-banner" role="alert">${this.todoError}</p>` : ""}
            ${
              this.loading
                ? html`<div class="list-state" role="status">
                    正在載入待辦…
                  </div>`
                : this.todos.length
                  ? html`<ul class="todo-list">
                      ${this.todos.map((todo) => this.renderTodo(todo))}
                    </ul>`
                  : html`<div class="empty-state">
                      <span class="empty-mark">${this.icon("check")}</span>
                      <p>清單還是空的</p>
                      <span>輸入一件待辦，開始整理。</span>
                    </div>`
            }
            ${this.todos.length ? html`<footer class="list-footer"><span>已完成 ${done} 件</span></footer>` : ""}
          </section>`;
  }
  renderOllamaOptions() {
    // 已安裝模型排在前面，接著保留預設與先前選取的名稱。查詢失敗不等於尚未安裝。
    const choices = new Map(this.installedModels);
    const presets = [...this.modelMenu.models.ollama, this.ollamaModel, this.customModel.trim()];
    for (const name of presets) {
      if (name && name !== CUSTOM_MODEL && !choices.has(modelKey(name))) choices.set(modelKey(name), name);
    }
    return html`${Array.from(choices, ([key, name]) => {
      const missing = this.installedModels !== null && !this.installedModels.has(key);
      return html`<option value=${name} class=${missing ? "missing" : "available"}
        .selected=${key === modelKey(this.ollamaModel)}>${name}${missing ? "（未安裝）" : ""}</option>`;
    })}
      <option value=${CUSTOM_MODEL} .selected=${this.ollamaModel === CUSTOM_MODEL}>自行輸入</option>`;
  }
  renderModelFields() {
    if (!this.modelMenu) return "";
    if (this.modelMenu.mock) return html`<p class="model-hint">模擬模式 · 不會呼叫模型</p>`;
    const local = this.provider === "ollama";
    const busy = this.agentBusy || this.confirmationBusy || this.loadingModels;
    const custom = local && this.ollamaModel === CUSTOM_MODEL;
    const hint = this.missingModel && this.installedModels.size
      ? "選取的模型尚未安裝，請改選已安裝的模型或安裝後再查詢。"
      : this.modelHint;
    return html`<div class="model-fields">
      <label>AI 供應商
        <select id="provider" @change=${this.changeProvider} ?disabled=${busy}>
          ${Object.entries(PROVIDERS).map(([id, name]) =>
            html`<option value=${id} ?selected=${this.provider === id}>${name}</option>`)}
        </select>
      </label>
      <label ?hidden=${!local}>模型
        <select id="model-ollama" class=${this.missingModel ? "missing" : ""}
          @change=${(event) => (this.ollamaModel = event.target.value)} ?disabled=${busy || !local}>
          ${this.renderOllamaOptions()}
        </select>
      </label>
      ${CLOUD_PROVIDERS.map((id) =>
        html`<label ?hidden=${this.provider !== id}>模型
          <select id=${`model-${id}`} required ?disabled=${busy || this.provider !== id}>
            ${this.modelMenu.models[id].map((name) => html`<option value=${name}>${name}</option>`)}
          </select>
        </label>`)}
      <label class="connection" ?hidden=${!custom}>模型 ID
        <input id="custom-model" required autocomplete="off" spellcheck="false" maxlength="200"
          placeholder="例如 qwen3.5:4b" .value=${this.customModel} ?disabled=${busy || !custom}
          @input=${(event) => (this.customModel = event.target.value)} />
      </label>
      <div class="connection" ?hidden=${!local}>
        <label for="ollama-url">Ollama URL</label>
        <div class="mode-controls">
          <input id="ollama-url" type="url" required autocomplete="off" spellcheck="false"
            pattern="https?://[^@?#\\/\\s]+/?" title="請輸入 Ollama 位址，例如 http://localhost:11434，勿附加金鑰或路徑。"
            .value=${this.ollamaUrl} ?disabled=${busy || !local}
            @input=${(event) => {
              this.ollamaUrl = event.target.value;
              this.installedModels = null;
              this.modelHint = "";
            }} />
          <button type="button" class="text-action" ?disabled=${busy} @click=${this.loadInstalledModels}>
            ${this.loadingModels ? "查詢中…" : "查詢模型"}
          </button>
        </div>
        ${hint ? html`<span class="model-hint" role="status">
          ${hint}
        </span>` : ""}
      </div>
      ${CLOUD_PROVIDERS.map((id) =>
        html`<div class="connection" ?hidden=${this.provider !== id}>
          <label for=${`key-${id}`}>${PROVIDERS[id]} API Key</label>
          <input class="provider-key" type="password" id=${`key-${id}`} spellcheck="false"
            required autocomplete="off" ?disabled=${busy || this.provider !== id}
            aria-describedby=${`hint-${id}`} placeholder="輸入本次使用的 API Key" />
          <span class="model-hint" id=${`hint-${id}`}>任務會送往 ${PROVIDERS[id]}，可能產生費用。金鑰僅用於本次請求。</span>
        </div>`)}
    </div>`;
  }
  renderAssistantForm() {
    if (this.tab === "weather") {
      return html`<form class="mode-form" @submit=${this.submitWeather}>
        <div class="mode-controls">
          <label class="sr-only" for="city-select">選擇城市</label>
          <select id="city-select" name="city" .value=${this.city} ?disabled=${this.agentBusy || this.confirmationBusy}>
            <option value="臺北">臺北</option>
            <option value="臺中">臺中</option>
            <option value="高雄">高雄</option>
          </select>
          <button class="primary-button" ?disabled=${this.agentBusy || this.confirmationBusy}>查詢天氣</button>
        </div>
      </form>`;
    }

    const length = this.prompt.trim().length;
    const tooLong = this.promptLengthError;
    return html`<form class="mode-form" autocomplete="off" @submit=${this.submitTask}>
      ${this.renderModelFields()}
      <div class="mode-label">
        <label for="task-prompt">任務內容</label>
        <span id="task-length">${length} / ${MAX_TASK_LENGTH}</span>
      </div>
      <div class="mode-controls">
        <textarea id="task-prompt" name="prompt" rows="2" required
          aria-describedby=${tooLong ? "task-length task-prompt-error" : "task-length"} aria-invalid=${tooLong ? "true" : "false"}
          placeholder="例如準備週會簡報" .value=${this.prompt}
          @input=${(event) => {
            this.prompt = event.target.value;
            if (this.prompt.trim().length <= MAX_TASK_LENGTH) this.promptLengthError = false;
          }}
          @blur=${() => (this.promptLengthError = this.prompt.trim().length > MAX_TASK_LENGTH)}
          @keydown=${this.onTaskKeydown} ?disabled=${this.agentBusy || this.confirmationBusy}></textarea>
        <button class="primary-button" ?disabled=${!this.canSubmitTask}>
          ${this.agentBusy ? "整理中…" : "拆解任務"}
        </button>
      </div>
      ${tooLong ? html`<p class="error-banner" id="task-prompt-error">任務內容過長，請縮短至 ${MAX_TASK_LENGTH} 字以內。</p>` : ""}
    </form>`;
  }
  renderAssistantOutput() {
    const showWeatherSource = this.result?.mode === "weather";
    const selectedItems = this.selectedItems();
    const sendableItems = this.sendableSelectedItems();
    const addedCount = selectedItems.filter((item) => this.suggestionOutcomes.get(item.id) === "added").length;
    const unknownCount = selectedItems.filter((item) => this.suggestionOutcomes.get(item.id) === "unknown").length;
    const failedCount = selectedItems.filter((item) => this.suggestionOutcomes.get(item.id) === "failed").length;
    const submitLabel = sendableItems.length
      ? failedCount === sendableItems.length ? `重試加入 ${sendableItems.length} 項` : `加入已選取 ${sendableItems.length} 項`
      : unknownCount ? "請核對待辦清單" : addedCount ? `已加入 ${addedCount} 項` : "加入已選取 0 項";
    return html`<div class="assistant-output">
      <div class="output-status">
        <span role="status" aria-live="polite">
          ${this.agentBusy ? html`<span class="status-dot" aria-hidden="true"></span>` : ""}${this.assistantStatus}
        </span>
        ${this.agentBusy || this.result || this.runFailed ? html`<span class="elapsed">用戶端計時 ${this.elapsedLabel(this.runElapsed)}</span>` : ""}
        ${this.result?.virtualThread === true ? html`<span class="thread-note">· 虛擬執行緒</span>` : ""}
      </div>
      ${this.answer && !(this.tab === "task" && this.suggestions.length) ? html`<p class="assistant-answer">${this.answer}</p>` : ""}
      ${this.assistantError ? html`<p class="error-banner" role="alert">${this.assistantError}</p>` : ""}
      <div id="assistant-surface" class="a2ui-host"></div>
      ${this.tab === "task" && this.suggestions.length ? html`<section class="suggestion-confirm" aria-label="確認任務建議">
        <p aria-live="polite">已選取 ${this.selectedCount} 項。${addedCount ? `已加入 ${addedCount} 項。` : ""}${failedCount ? `${failedCount} 項明確失敗，可重試。` : ""}${unknownCount ? `另有 ${unknownCount} 項待核對。` : this.taskRunReady && !addedCount && !failedCount ? "確認後逐筆加入待辦。" : this.taskRunReady ? "" : "等待助理完成後才能加入。"}</p>
        ${this.suggestions.some((item) => this.suggestionOutcomes.has(item.id)) ? html`<ul class="suggestion-results">
          ${this.suggestions.filter((item) => this.suggestionOutcomes.has(item.id)).map((item) => {
            const status = this.suggestionOutcomes.get(item.id);
            const label = status === "added" ? "已加入" : status === "failed" ? "加入失敗，可重試" : status === "unknown" ? "結果待確認，請核對清單" : "加入中…";
            return html`<li>${item.title}<span>${label}</span></li>`;
          })}
        </ul>` : ""}
        <button class="primary-button suggestion-submit" type="button"
          ?disabled=${!this.taskRunReady || !sendableItems.length || this.agentBusy || this.confirmationBusy}
          @click=${() => this.confirmSuggestions()}>
          ${this.confirmationBusy ? "逐筆加入中…" : submitLabel}
        </button>
      </section>` : ""}
      ${showWeatherSource ? html`<a class="source-link" href="https://open-meteo.com/en/docs#current" target="_blank" rel="noreferrer">天氣資料說明 ↗</a>` : ""}
    </div>`;
  }
  renderAssistantTabPanel(tab) {
    const active = this.tab === tab;
    return html`<div role="tabpanel" id=${`assistant-panel-${tab}`} aria-labelledby=${`assistant-tab-${tab}`} ?hidden=${!active}>
      ${active ? html`${this.renderAssistantForm()}${this.renderAssistantOutput()}` : ""}
    </div>`;
  }
  renderAssistantPanel() {
    const taskModel = this.tab === "task" ? this.taskDataModel() : {};
    const safeModel = { selected: Object.fromEntries(TASK_STEP_IDS.map((id) => [id, taskModel.selected?.[id] === true])) };
    const weatherModel = this.weatherData
      ? { weather: Object.fromEntries(WEATHER_FIELDS.filter((key) => typeof this.weatherData[key] === "string").map((key) => [key, this.weatherData[key]])) }
      : {};
    return html`<section class="assistant-panel" aria-labelledby="assistant-heading">
      <div class="assistant-head">
        <h2 id="assistant-heading">任務助理</h2>
        ${this.agentBusy ? html`<span class="working-label">處理中…</span>` : ""}
      </div>
      <div class="assistant-tabs" role="tablist" aria-label="助理功能" @keydown=${this.onAssistantTabKeydown}>
        <button id="assistant-tab-task" type="button" role="tab" aria-controls="assistant-panel-task"
          aria-selected=${this.tab === "task"} tabindex=${this.tab === "task" ? "0" : "-1"}
          class=${this.tab === "task" ? "selected" : ""} ?disabled=${this.agentBusy || this.confirmationBusy}
          @click=${() => this.selectTab("task")}>拆解任務</button>
        <button id="assistant-tab-weather" type="button" role="tab" aria-controls="assistant-panel-weather"
          aria-selected=${this.tab === "weather"} tabindex=${this.tab === "weather" ? "0" : "-1"}
          class=${this.tab === "weather" ? "selected" : ""} ?disabled=${this.agentBusy || this.confirmationBusy}
          @click=${() => this.selectTab("weather")}>天氣查詢</button>
      </div>
      ${this.renderAssistantTabPanel("task")}
      ${this.renderAssistantTabPanel("weather")}
      <details class="event-details" ?open=${this.recordOpen}
        @toggle=${(event) => { this.recordOpen = event.currentTarget.open; }}>
        <summary>
          執行紀錄
          <span>${this.eventCount > this.events.length ? `最近 ${this.events.length} 個，共 ${this.eventCount} 個事件` : this.eventCount ? `${this.eventCount} 個事件` : "AG-UI 事件"}</span>
        </summary>
        ${this.runSteps.length ? html`<ol class="run-steps" aria-label="本次執行步驟">
          ${this.runSteps.map((step) => html`<li class=${`run-step ${step.state}`}>
            <span class="step-indicator" aria-hidden="true">${step.state === "done" ? "✓" : step.state === "failed" ? "!" : step.state === "unpaired" ? "·" : ""}</span>
            <span class="step-copy">
              <span class="step-name">${STEP_LABELS[step.name] || (step.name ? `步驟：${step.name}` : "未命名步驟")}</span>
              ${step.state === "failed" ? html`<span class="step-note">執行中斷</span>` : ""}
              ${step.state === "unpaired" ? html`<span class="step-note">未收到步驟完成事件</span>` : ""}
              ${!STEP_LABELS[step.name] ? html`<span class="step-note">此步驟名稱由伺服器提供</span>` : ""}
            </span>
            <span class="step-time">${this.elapsedLabel(step.elapsed)}</span>
          </li>`)}
        </ol>` : ""}
        <div class="event-list">
          ${this.events.length
            ? this.events.map((item) => html`<div class="event-row">
                <code>${item.type}</code><span>${EVENT_LABELS[item.type] || "收到未列出的 AG-UI 事件"}</span>
                <time>${this.elapsedLabel(item.elapsed)}</time>
              </div>`)
            : html`<span>執行後會顯示 AG-UI 事件</span>`}
        </div>
        ${this.activityRecords.length ? html`<div class="activity-inspector">
          <details><summary>A2UI JSON</summary><pre>${this.activityRecords.map((record) => `${record.text}${record.truncated ? "\n…內容已截斷" : ""}`).join("\n\n")}</pre></details>
          <details><summary>元件樹</summary><pre>${JSON.stringify(this.componentTree, null, 2)}</pre></details>
          <details><summary>Surface dataModel</summary><pre>${JSON.stringify(this.tab === "weather" ? weatherModel : safeModel, null, 2)}</pre></details>
          ${this.tab === "task" ? html`<details><summary>本地 Action</summary><pre>${JSON.stringify(this.localActions, null, 2)}</pre></details>` : ""}
        </div>` : ""}
      </details>
    </section>`;
  }
  render() {
    const done = this.todos.filter((todo) => todo.completed).length;
    const active = this.todos.length - done;
    return html`<div class="workspace">
      ${this.renderTodoPanel(done, active)}
      ${this.renderAssistantPanel()}
    </div>`;
  }
}
customElements.define("dayfold-app", DayfoldApp);
