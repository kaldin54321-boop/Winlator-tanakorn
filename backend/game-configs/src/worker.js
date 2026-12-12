import { handleGameConfigs } from "./game-configs.js";

export default {
  async fetch(request, env, ctx) {
    const response = await handleGameConfigs(request, env, ctx);
    return response || new Response("Not found", { status: 404 });
  },
};
