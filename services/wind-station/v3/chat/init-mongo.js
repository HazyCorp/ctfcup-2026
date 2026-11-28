db = db.getSiblingDB("windchat");

db.createUser({
  user: "chat",
  pwd: "chat-pass-42",
  roles: [{ role: "readWrite", db: "windchat" }]
});
