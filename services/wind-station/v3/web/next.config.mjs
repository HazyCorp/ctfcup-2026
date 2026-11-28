const api = process.env.WS_API_URL || "http://wind-station-api:8080";

const config = {
  output: "standalone",
  poweredByHeader: false,
  reactStrictMode: true,
  async rewrites() {
    return [
      { source: "/api/:path*", destination: `${api}/api/:path*` },
      { source: "/healthz", destination: `${api}/healthz` }
    ];
  }
};

export default config;
