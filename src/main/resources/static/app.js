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

const BASIC_CATALOG_ID =
  "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json";
const SUGGESTION_CATALOG_ID = "urn:dayfold:todo:v1";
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
  TEXT_MESSAGE_START: "文字訊息開始",
  TEXT_MESSAGE_CONTENT: "收到一段文字",
  TEXT_MESSAGE_END: "文字訊息結束",
  ACTIVITY_SNAPSHOT: "更新 A2UI 卡片",
  RUN_FINISHED: "助理執行完成",
  RUN_ERROR: "助理執行錯誤",
};

const SuggestionApi = {
  name: "SuggestionStep",
  schema: z.object({ title: z.string() }),
};
class SuggestionStepElement extends A2uiLitElement {
  api = SuggestionApi;
  static styles = css`
    :host {
      display: block;
    }
    .step {
      display: flex;
      align-items: center;
      gap: 12px;
      padding: 12px 0;
      border-bottom: 1px solid #e8edf5;
    }
    .step:last-child {
      border-bottom: 0;
    }
    .index {
      display: grid;
      place-items: center;
      width: 28px;
      height: 28px;
      border-radius: 50%;
      background: #edf3ff;
      color: #3159c9;
      font: 650 12px/1 system-ui;
      flex: none;
    }
    .title {
      min-width: 0;
      flex: 1;
      color: #28354c;
      font: 500 14px/1.45 system-ui;
      overflow-wrap: anywhere;
    }
    .add {
      flex: none;
      border: 0;
      background: transparent;
      color: #3159c9;
      font: 650 13px system-ui;
      padding: 8px;
      cursor: pointer;
      border-radius: 8px;
      white-space: nowrap;
    }
    .add:hover {
      background: #edf3ff;
    }
    .add:disabled {
      opacity: 0.55;
      cursor: wait;
    }
    .add:focus-visible {
      outline: 2px solid #3159c9;
      outline-offset: 2px;
    }
  `;
  constructor() {
    super();
    this.adding = false;
  }
  render() {
    const title = this.controller.props.title;
    return html`<div class="step">
      <span class="index" aria-hidden="true"
        >•</span
      ><span class="title">${title}</span
      ><button
        class="add"
        type="button"
        ?disabled=${this.adding}
        @click=${this.add}
      >
        ${this.adding ? "加入中…" : "加入待辦"}
      </button>
    </div>`;
  }
  async add() {
    if (this.adding) return;
    this.adding = true;
    this.requestUpdate();
    try {
      await this.context.dispatchAction({
        event: {
          name: "add_suggested_todo",
          context: { title: this.controller.props.title },
        },
      });
    } finally {
      this.adding = false;
      this.requestUpdate();
    }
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
    result: { state: true },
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
    this.result = null;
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
      throw new Error(detail);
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
    if (action.name !== "add_suggested_todo") return;
    const title = String(action.context?.title ?? "");
    if (!title.trim()) {
      this.assistantError = "建議內容是空的，無法加入。";
      return;
    }
    const added = await this.addTodo(title);
    if (added) {
      this.assistantStatus = this.result?.mode === "mock" ? "已將模擬建議加入待辦" : `已加入「${title.trim()}」`;
    }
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
    if (this.agentBusy) return;
    this.agentBusy = true;
    this.assistantError = "";
    this.answer = "";
    this.events = [];
    this.eventCount = 0;
    this.result = null;
    this.runFailed = false;
    this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
    this.setupProcessor();
    this.assistantStatus = this.tab === "weather" ? "正在查詢天氣…" : "正在拆解任務…";
    const runId = crypto.randomUUID();
    this.activeRunId = runId;
    // 每次執行綁定自己的 ID，忽略舊 run 遲到的事件，避免覆蓋目前畫面。
    const agent = new HttpAgent({
      url: "/api/agent",
      threadId: this.threadId,
      initialMessages: [{ role: "user", id: crypto.randomUUID(), content }],
      headers: { Accept: "text/event-stream", ...(apiKey ? { "X-API-Key": apiKey } : {}) },
    });
    try {
      const input = forwardedProps ? { runId, forwardedProps } : { runId };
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
    this.runFailed = true;
    this.assistantError = message;
    this.assistantStatus = "執行失敗";
    this.answer = "";
    this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
  }
  receiveAgentEvent(event) {
    this.events = [...this.events, event.type].slice(-8);
    this.eventCount += 1;
    if (this.runFailed) return;
    if (event.type === "TEXT_MESSAGE_CONTENT") {
      // delta 只包含新增片段，需串接後才是完整訊息。
      this.answer += event.delta || "";
    }
    if (
      event.type === "ACTIVITY_SNAPSHOT" &&
      event.activityType === "a2ui-surface"
    ) {
      // 文字 delta 是給人看的內容，snapshot 才是交給 A2UI renderer 的畫面資料。
      const ops = event.content?.a2ui_operations || [];
      try {
        this.processor.processMessages(ops);
        this.answer = "";
      } catch {
        this.failAgent("助理畫面無法顯示，請重試。");
      }
    }
    if (event.type === "RUN_ERROR") {
      this.failAgent(event.message || "助理無法完成這次請求，請稍後再試。");
    }
    if (event.type === "RUN_FINISHED") {
      this.result = event.result ?? {};
      if (this.result.mode === "mock") {
        this.assistantStatus = "模擬結果 · 未呼叫模型";
      } else {
        this.assistantStatus = this.tab === "weather" ? "天氣資料已更新" : `${PROVIDERS[this.result.mode]} · 整理完成`;
      }
    }
  }
  get canSubmitTask() {
    if (!this.modelMenu || this.agentBusy || this.loadingModels || this.missingModel) return false;
    if (this.provider === "ollama" && this.ollamaModel === CUSTOM_MODEL && !this.customModel.trim()) return false;
    const length = this.prompt.trim().length;
    return length > 0 && length <= MAX_TASK_LENGTH;
  }
  submitTask(event) {
    event.preventDefault();
    if (!this.canSubmitTask) return;
    const task = this.prompt.trim();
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
  submitWeather(event) {
    event.preventDefault();
    const city = String(
      new FormData(event.currentTarget).get("city") || "臺北",
    );
    this.city = city;
    this.runAgent(city, { mode: "weather" });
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
    if (this.agentBusy || this.tab === tab) return;
    this.activeRunId = null;
    this.tab = tab;
    this.assistantError = "";
    this.answer = "";
    this.result = null;
    this.events = [];
    this.eventCount = 0;
    this.assistantStatus = tab === "weather" ? "選擇城市後查詢" : TASK_HINT;
    this.renderRoot.querySelector("#assistant-surface")?.replaceChildren();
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
    const busy = this.agentBusy || this.loadingModels;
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
          <select id="city-select" name="city" .value=${this.city} ?disabled=${this.agentBusy}>
            <option value="臺北">臺北</option>
            <option value="臺中">臺中</option>
            <option value="高雄">高雄</option>
          </select>
          <button class="primary-button" ?disabled=${this.agentBusy}>查詢天氣</button>
        </div>
      </form>`;
    }

    const length = this.prompt.trim().length;
    const tooLong = length > MAX_TASK_LENGTH;
    return html`<form class="mode-form" autocomplete="off" @submit=${this.submitTask}>
      ${this.renderModelFields()}
      <div class="mode-label">
        <label for="task-prompt">任務內容</label>
        <span id="task-length">${length} / ${MAX_TASK_LENGTH}</span>
      </div>
      <div class="mode-controls">
        <textarea id="task-prompt" name="prompt" rows="2" required
          aria-describedby="task-length" aria-invalid=${tooLong}
          placeholder="例如準備週會簡報" .value=${this.prompt}
          @input=${(event) => (this.prompt = event.target.value)}
          @keydown=${this.onTaskKeydown} ?disabled=${this.agentBusy}></textarea>
        <button class="primary-button" ?disabled=${!this.canSubmitTask}>
          ${this.agentBusy ? "整理中…" : "拆解任務"}
        </button>
      </div>
      ${tooLong ? html`<p class="error-banner" role="alert">任務內容過長，請縮短至 ${MAX_TASK_LENGTH} 字以內。</p>` : ""}
    </form>`;
  }
  renderAssistantPanel() {
    const showWeatherSource = this.result?.mode === "weather";
    return html`<section class="assistant-panel" aria-labelledby="assistant-heading">
            <div class="assistant-head">
              <h2 id="assistant-heading">任務助理</h2>
              ${this.agentBusy ? html`<span class="working-label" role="status">處理中…</span>` : ""}
            </div>
            <div class="assistant-tabs" role="tablist" aria-label="助理功能">
              <button
                type="button"
                role="tab"
                aria-selected=${this.tab === "task"}
                class=${this.tab === "task" ? "selected" : ""}
                ?disabled=${this.agentBusy}
                @click=${() => this.selectTab("task")}
              >
                拆解任務</button
              ><button
                type="button"
                role="tab"
                aria-selected=${this.tab === "weather"}
                class=${this.tab === "weather" ? "selected" : ""}
                ?disabled=${this.agentBusy}
                @click=${() => this.selectTab("weather")}
              >
                天氣查詢
              </button>
            </div>
            ${this.renderAssistantForm()}
            <div class="assistant-output">
              <p class="output-status" role="status">${this.assistantStatus}${this.result?.virtualThread === true ? html` <span class="thread-note">· 虛擬執行緒</span>` : ""}</p>
              ${this.answer ? html`<p class="assistant-answer">${this.answer}</p>` : ""}
              ${this.assistantError ? html`<p class="error-banner" role="alert">${this.assistantError}</p>` : ""}
              <div id="assistant-surface" class="a2ui-host"></div>
              ${showWeatherSource ? html`<a class="source-link" href="https://open-meteo.com/en/docs#current" target="_blank" rel="noreferrer">天氣資料說明 ↗</a>` : ""}
            </div>
            <details class="event-details">
              <summary>
                AG-UI 事件
                <span
                  >${this.eventCount > 8 ? "最近 8 個" : this.eventCount ? `${this.eventCount} 個事件` : ""}</span
                >
              </summary>
              <div class="event-list">
                ${this.events.length
                  ? this.events.map(
                      (type) => html`<div class="event-row">
                        <code>${type}</code>
                        <span>${EVENT_LABELS[type] || "收到未列出的 AG-UI 事件"}</span>
                      </div>`,
                    )
                  : html`<span>執行後會顯示 AG-UI 事件</span>`}
              </div>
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
