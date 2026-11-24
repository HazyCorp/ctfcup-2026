FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/wind-chat ./cmd/chat

FROM alpine:3.20
RUN adduser -D -u 10002 chat
COPY --from=build /out/wind-chat /usr/local/bin/wind-chat
USER chat
EXPOSE 8080 8083
CMD ["/usr/local/bin/wind-chat"]
