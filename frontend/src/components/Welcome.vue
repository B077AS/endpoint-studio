<script setup lang="ts">
// What the main area shows when no request is open: type a URL and press Enter, or start from a collection.
import { ref } from 'vue';
import { newCollection, newRequestIn } from '../actions';
import { applyTypedUrl, newRequest } from '../model';
import { newScratch, send } from '../stores/editor';
import { openModal } from '../stores/ui';

const url = ref('');

function go() {
  const spec = newRequest('GET');
  applyTypedUrl(spec, url.value.trim());
  const doc = newScratch(spec);
  if (url.value.trim()) void send(doc);
}
import LogoMark from './ui/LogoMark.vue';
</script>

<template>
  <div class="welcome">
    <div class="box">
      <LogoMark :size="40" class="logo" />
      <h1>Send a request</h1>
      <form class="quick" @submit.prevent="go">
        <input v-model="url" class="field mono" placeholder="https://api.example.com/v1/users" aria-label="URL" spellcheck="false" autofocus />
        <button class="btn primary" type="submit">Send</button>
      </form>
      <div class="actions">
        <button class="link" @click="newRequestIn(null, 'http')">New request <kbd>Ctrl N</kbd></button>
        <button class="link" @click="newRequestIn(null, 'soap')">New SOAP request</button>
        <button class="link" @click="newCollection">New collection</button>
        <button class="link" @click="openModal('import')">Import Postman, Insomnia, OpenAPI, WSDL, HAR or cURL</button>
      </div>
      <p class="faint tip">Everything stays on this computer. No account, no sync. <kbd>Ctrl K</kbd> finds anything.</p>
    </div>
  </div>
</template>

<style scoped>
.welcome {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
}
.box {
  width: min(620px, 100%);
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.logo {
  margin-bottom: 4px;
}
h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
}
.quick {
  display: flex;
  gap: 8px;
}
.quick .field {
  flex: 1;
  height: 36px;
}
.quick .btn {
  height: 36px;
  min-width: 84px;
}
.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
}
.actions .link {
  font-size: var(--fs);
}
.tip {
  margin: 8px 0 0;
  font-size: var(--fs-sm);
}
</style>
