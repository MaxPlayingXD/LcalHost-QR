// LocalHost QR API client — browser JavaScript / ES module
// Create a read-only or read/write token in the in-app Database & API Manager.
// Never place the administrator token in public client-side code.

export function createLocalHostApi({ baseUrl, token }) {
  const root = baseUrl.replace(/\/+$/, "");

  async function request(path, options = {}) {
    const headers = new Headers(options.headers || {});
    if (token) headers.set("Authorization", `Bearer ${token}`);
    if (options.body && !(options.body instanceof FormData)) {
      headers.set("Content-Type", "application/json");
    }

    const response = await fetch(root + path, { ...options, headers });
    const contentType = response.headers.get("content-type") || "";
    const result = contentType.includes("application/json")
      ? await response.json()
      : await response.arrayBuffer();

    if (!response.ok) {
      const message = result?.error || `HTTP ${response.status}`;
      throw new Error(message);
    }
    return result;
  }

  return {
    health: () => request("/health"),
    tables: () => request("/tables"),
    rows: (table) => request(`/data/${encodeURIComponent(table)}`),
    insert: (table, record) => request(`/data/${encodeURIComponent(table)}`, {
      method: "POST",
      body: JSON.stringify(record),
    }),
    update: (table, id, changes) => request(
      `/data/${encodeURIComponent(table)}/${encodeURIComponent(id)}`,
      { method: "PATCH", body: JSON.stringify(changes) }
    ),
    remove: (table, id) => request(
      `/data/${encodeURIComponent(table)}/${encodeURIComponent(id)}`,
      { method: "DELETE" }
    ),
    stats: () => request("/stats"),
    files: () => request("/storage"),
    removeFile: (name) => request(`/storage/${encodeURIComponent(name)}`, {
      method: "DELETE",
    }),
    register: (username, password) => request("/auth/register", {
      method: "POST",
      body: JSON.stringify({ username, password }),
    }),
    login: (username, password) => request("/auth/login", {
      method: "POST",
      body: JSON.stringify({ username, password }),
    }),
    me: (sessionToken) => request("/auth/me", {
      headers: { Authorization: `Bearer ${sessionToken}` },
    }),
    upload: async (file) => {
      const bytes = new Uint8Array(await file.arrayBuffer());
      let binary = "";
      for (let offset = 0; offset < bytes.length; offset += 0x8000) {
        binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000));
      }
      return request("/storage", {
        method: "POST",
        body: JSON.stringify({
          name: file.name,
          mimeType: file.type || "application/octet-stream",
          base64: btoa(binary),
        }),
      });
    },
  };
}

// Example:
// const api = createLocalHostApi({
//   baseUrl: "http://192.168.1.12:8080/__api/v1",
//   token: "PASTE_A_PROJECT_READ_OR_WRITE_TOKEN_HERE",
// });
// const { tables } = await api.tables();
// console.log(tables);
