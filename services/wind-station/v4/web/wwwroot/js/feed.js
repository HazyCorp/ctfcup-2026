wsWhenReady(function () {
  async function load() {
    const r = await wsApi("/api/feed");
    const tbody = document.querySelector("#feed-table tbody");
    tbody.innerHTML = "";
    if (r.status === 200 && Array.isArray(r.body)) {
      r.body.forEach(function (o) {
        const tr = document.createElement("tr");
        tr.innerHTML = "<td>" + wsEsc(o.username) + "</td><td>" + wsEsc(o.city) + "</td><td>"
          + wsEsc(o.temperature) + "</td><td>" + wsEsc(o.wind_speed) + "</td><td>"
          + wsEsc(o.pressure) + "</td><td>" + wsEsc(o.humidity) + "</td><td>"
          + wsEsc(o.precipitation) + "</td>";
        tbody.appendChild(tr);
      });
    }
  }
  load();
});
