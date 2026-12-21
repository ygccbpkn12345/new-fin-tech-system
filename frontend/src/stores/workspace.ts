import { defineStore } from "pinia";
import { ref } from "vue";
import { api } from "../api";
export const useWorkspace = defineStore("workspace", () => {
  const connected = ref(false),
    workerUp = ref(false),
    lastChecked = ref("");
  async function check() {
    try {
      const h = await api.health();
      connected.value = true;
      workerUp.value = h.dependencies.some(
        (d) => d.name === "analysisWorker" && d.status === "UP",
      );
    } catch {
      connected.value = false;
      workerUp.value = false;
    } finally {
      lastChecked.value = new Date().toLocaleTimeString();
    }
  }
  return { connected, workerUp, lastChecked, check };
});
