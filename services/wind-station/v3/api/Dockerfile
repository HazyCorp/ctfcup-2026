FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/wind-api ./cmd/api

FROM alpine:3.20
RUN adduser -D -u 10001 app \
 && mkdir -p /var/lib/wind-station/attachments \
 && chown -R app:app /var/lib/wind-station
COPY --from=build /out/wind-api /usr/local/bin/wind-api
USER app
EXPOSE 8080
CMD ["/usr/local/bin/wind-api"]
