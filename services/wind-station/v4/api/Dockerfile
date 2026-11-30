FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /src
COPY Api.csproj .
RUN dotnet restore
COPY . .
RUN dotnet publish -c Release -o /out --no-restore

FROM mcr.microsoft.com/dotnet/aspnet:10.0
RUN apt-get update \
 && apt-get install -y --no-install-recommends wget \
 && rm -rf /var/lib/apt/lists/*
RUN useradd -m -u 10001 wind-station \
 && mkdir -p /var/lib/wind-station/attachments/outbox /var/lib/wind-station/attachments/archive \
 && chown -R wind-station:wind-station /var/lib/wind-station
COPY --from=build /out /app
WORKDIR /app
USER wind-station
ENV ASPNETCORE_URLS=http://0.0.0.0:8080
EXPOSE 8080
ENTRYPOINT ["dotnet", "/app/Api.dll"]
