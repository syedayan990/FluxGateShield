// AUD-11 - least-privilege MongoDB user for the Analytics service (production, compose.prod.yaml).
// Runs ONCE, only when the mongo-data volume is empty (/docker-entrypoint-initdb.d). For an existing volume see
// DEPLOYMENT.md "Upgrade: Analytics MongoDB user". Credentials come from the container environment (never in this file).
const user = process.env.ANALYTICS_MONGO_USERNAME;
const pwd = process.env.ANALYTICS_MONGO_PASSWORD;
if (!user || !pwd) {
  throw new Error("ANALYTICS_MONGO_USERNAME and ANALYTICS_MONGO_PASSWORD must be set for the mongo container");
}
db.getSiblingDB("flux_gate_shield_analytics").createUser({
  user: user,
  pwd: pwd,
  roles: [{ role: "readWrite", db: "flux_gate_shield_analytics" }]
});
print("FluxGateShield: analytics user created with readWrite on flux_gate_shield_analytics");
