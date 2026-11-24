wsWhenReady(function () {
  const roomInput = document.getElementById("room-input");
  const state = document.getElementById("ws-state");
  const list = document.getElementById("messages");
  const searchResults = document.getElementById("search-results");
  const sendNote = document.getElementById("send-note");
  roomInput.value = localStorage.getItem("ws_room") || "r_observers";

  let socket = null;

  function renderMessages(box, messages) {
    box.innerHTML = "";
    (messages || []).forEach(function (m) {
      const li = document.createElement("li");
      const when = new Date((m.created || 0) * 1000).toLocaleString("ru-RU");
      let html = "<strong>" + wsEsc(m.user) + "</strong> <span class=\"muted\">" + wsEsc(when) + "</span><p>" + wsEsc(m.text) + "</p>";
      if (m.attachment) {
        html += "<a href=\"/api/chat/attachments?name=" + encodeURIComponent(m.attachment) + "\">вложение " + wsEsc(m.attachment) + "</a>";
      }
      li.innerHTML = html;
      box.appendChild(li);
    });
  }

  async function reload() {
    const r = await wsApi("/api/chat/messages?room=" + encodeURIComponent(roomInput.value));
    if (r.status === 200 && r.body) {
      renderMessages(list, r.body.messages);
    } else if (r.status === 403) {
      list.innerHTML = "<li>доступ запрещён</li>";
    } else if (r.status === 404) {
      list.innerHTML = "<li>комнаты ещё нет</li>";
    }
  }

  function connect() {
    if (socket) {
      try { socket.close(); } catch (e) {}
    }
    const proto = location.protocol === "https:" ? "wss" : "ws";
    socket = new WebSocket(proto + "://" + location.host + "/api/chat/ws?token=" + encodeURIComponent(wsToken()));
    socket.onopen = function () {
      state.textContent = "соединение установлено";
      socket.send(JSON.stringify({ action: "list", room: roomInput.value }));
    };
    socket.onmessage = function (ev) {
      try {
        const data = JSON.parse(ev.data);
        if (data.messages) {
          renderMessages(list, data.messages);
        } else if (data.error) {
          state.textContent = data.error;
        }
      } catch (e) {}
    };
    socket.onclose = function () {
      state.textContent = "нет соединения";
    };
  }

  document.getElementById("room-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    localStorage.setItem("ws_room", roomInput.value);
    connect();
  });

  document.getElementById("send-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const text = ev.target.querySelector("[name='text']").value;
    const file = document.getElementById("attach-file").files[0];
    let attachment = "";
    if (file) {
      const form = new FormData();
      form.append("kind", "outbox");
      form.append("file", file);
      const up = await wsApi("/api/chat/attachments", { method: "POST", body: form });
      if (up.status !== 200 || !up.body || !up.body.name) {
        sendNote.textContent = (up.body && up.body.error) || "вложение не загружено";
        return;
      }
      attachment = up.body.name;
    }
    const r = await wsApi("/api/chat/message", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ room: roomInput.value, text: text, attachment: attachment }),
    });
    if (r.status === 200) {
      sendNote.textContent = "отправлено";
      ev.target.reset();
      localStorage.setItem("ws_room", roomInput.value);
      reload();
    } else {
      sendNote.textContent = (r.body && r.body.error) || "ошибка отправки";
    }
  });

  document.getElementById("search-form").addEventListener("submit", async function (ev) {
    ev.preventDefault();
    const query = ev.target.querySelector("[name='query']").value;
    const r = await wsApi("/api/chat/search", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ room: roomInput.value, query: query }),
    });
    if (r.status === 200 && r.body) {
      renderMessages(searchResults, r.body.messages);
    }
  });

  if (wsToken()) {
    connect();
  } else {
    state.textContent = "нужен вход";
  }
});
