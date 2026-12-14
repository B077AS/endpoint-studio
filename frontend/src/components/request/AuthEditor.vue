<script setup lang="ts">
// Authentication as a form: pick a type, fill its fields. Every field takes {{variables}}. "Inherit" shows what the nearest folder or
// collection uses. OAuth 2 can fetch a token right away and shows the one it has.
import { mdiEyeOffOutline, mdiEyeOutline } from '@mdi/js';
import { computed, reactive, ref, watch } from 'vue';
import { api, type Auth, type OAuthToken } from '../../api';
import { AUTH_TYPES, authLabel } from '../../model';
import { toast, toastError } from '../../stores/ui';
import { currentId, ws } from '../../stores/workspace';
import { relativeTime } from '../../util';
import Icon from '../ui/Icon.vue';
import Picker from '../ui/Picker.vue';
import VarInput from './VarInput.vue';

const props = withDefaults(defineProps<{ auth: Auth; inherited?: { from: string; type: string } | null; itemId?: string | null; allowInherit?: boolean }>(), {
  inherited: null,
  itemId: null,
  allowInherit: true,
});

const shown = reactive<Record<string, boolean>>({});
const token = ref<OAuthToken | null>(null);
const fetching = ref(false);

const types = computed(() => AUTH_TYPES.filter((t) => props.allowInherit || t.type !== 'inherit').map((t) => ({ value: t.type, label: t.label })));

function f(name: string): string {
  return props.auth.fields[name] ?? '';
}

function set(name: string, value: string) {
  props.auth.fields[name] = value;
}

interface Field {
  name: string;
  label: string;
  secret?: boolean;
  placeholder?: string;
  options?: { value: string; label: string }[];
  hint?: string;
  when?: () => boolean;
}

const grant = computed(() => f('grantType') || 'client_credentials');

const fields = computed<Field[]>(() => {
  switch (props.auth.type) {
    case 'basic':
      return [{ name: 'username', label: 'Username' }, { name: 'password', label: 'Password', secret: true }];
    case 'bearer':
      return [{ name: 'token', label: 'Token', secret: true }, { name: 'prefix', label: 'Prefix', placeholder: 'Bearer' }];
    case 'apikey':
      return [
        { name: 'key', label: 'Name', placeholder: 'X-Api-Key' },
        { name: 'value', label: 'Value', secret: true },
        { name: 'in', label: 'Send in', options: [{ value: 'header', label: 'Header' }, { value: 'query', label: 'Query parameter' }, { value: 'cookie', label: 'Cookie' }] },
      ];
    case 'digest':
      return [
        { name: 'username', label: 'Username' },
        { name: 'password', label: 'Password', secret: true },
        {
          name: 'algorithm', label: 'Algorithm', hint: 'The server says which in its challenge; set one only to force it',
          options: [{ value: '', label: 'From the challenge' }, ...['MD5', 'MD5-sess', 'SHA-256', 'SHA-256-sess', 'SHA-512-256'].map((a) => ({ value: a, label: a }))],
        },
      ];
    case 'oauth2':
      return [
        {
          name: 'grantType', label: 'Grant',
          options: [
            { value: 'client_credentials', label: 'Client credentials' },
            { value: 'authorization_code', label: 'Authorization code (sign in)' },
            { value: 'password', label: 'Password' },
            { value: 'refresh_token', label: 'Refresh token' },
          ],
        },
        { name: 'authUrl', label: 'Authorization URL', when: () => grant.value === 'authorization_code', placeholder: 'https://auth.example.com/authorize' },
        { name: 'tokenUrl', label: 'Token URL', placeholder: 'https://auth.example.com/oauth/token' },
        { name: 'clientId', label: 'Client ID' },
        { name: 'clientSecret', label: 'Client secret', secret: true, hint: 'Leave empty for a public client' },
        { name: 'redirectUri', label: 'Redirect URI', when: () => grant.value === 'authorization_code', placeholder: 'http://127.0.0.1:53682/callback', hint: 'A loopback address; register the same with the provider' },
        { name: 'pkce', label: 'PKCE', when: () => grant.value === 'authorization_code', options: [{ value: 'true', label: 'On (S256)' }, { value: 'false', label: 'Off' }] },
        { name: 'username', label: 'Username', when: () => grant.value === 'password' },
        { name: 'password', label: 'Password', secret: true, when: () => grant.value === 'password' },
        { name: 'refreshToken', label: 'Refresh token', secret: true, when: () => grant.value === 'refresh_token' },
        { name: 'scope', label: 'Scope', placeholder: 'read write' },
        { name: 'audience', label: 'Audience' },
        { name: 'resource', label: 'Resource' },
        { name: 'clientAuth', label: 'Client authentication', options: [{ value: 'basic', label: 'Basic auth header' }, { value: 'body', label: 'In the request body' }] },
        { name: 'headerPrefix', label: 'Header prefix', placeholder: 'Bearer' },
        { name: 'addTo', label: 'Add token to', options: [{ value: 'header', label: 'Authorization header' }, { value: 'query', label: 'Query (access_token)' }] },
        { name: 'extraParams', label: 'Extra token parameters', placeholder: 'key=value&key2=value2' },
      ];
    case 'oauth1':
      return [
        { name: 'consumerKey', label: 'Consumer key' },
        { name: 'consumerSecret', label: 'Consumer secret', secret: true, hint: 'For RSA methods: the private key (PEM text or file path)' },
        { name: 'token', label: 'Access token' },
        { name: 'tokenSecret', label: 'Token secret', secret: true },
        {
          name: 'signatureMethod', label: 'Signature method',
          options: ['HMAC-SHA1', 'HMAC-SHA256', 'HMAC-SHA512', 'RSA-SHA1', 'RSA-SHA256', 'PLAINTEXT'].map((m) => ({ value: m, label: m })),
        },
        { name: 'addTo', label: 'Add parameters to', options: [{ value: 'header', label: 'Authorization header' }, { value: 'query', label: 'Query' }, { value: 'body', label: 'Form body' }] },
        { name: 'realm', label: 'Realm' },
        { name: 'callback', label: 'Callback URL' },
        { name: 'verifier', label: 'Verifier' },
      ];
    case 'awsv4':
      return [
        { name: 'accessKey', label: 'Access key' },
        { name: 'secretKey', label: 'Secret key', secret: true },
        { name: 'sessionToken', label: 'Session token', secret: true },
        { name: 'region', label: 'Region', placeholder: 'us-east-1' },
        { name: 'service', label: 'Service', placeholder: 'execute-api, s3, sqs…' },
        { name: 'unsignedPayload', label: 'Payload', options: [{ value: 'false', label: 'Signed (SHA-256 of the body)' }, { value: 'true', label: 'Unsigned (S3)' }] },
      ];
    default:
      return [];
  }
});

const visible = computed(() => fields.value.filter((field) => !field.when || field.when()));

function defaultOption(field: Field): string {
  return field.options?.[0]?.value ?? '';
}

async function refreshToken() {
  if (props.auth.type !== 'oauth2' || !ws.current) return;
  try {
    token.value = (await api.oauth2Cached(currentId(), props.itemId, props.auth, ws.activeEnvId)).token ?? null;
  } catch {
    token.value = null;
  }
}

async function getToken() {
  fetching.value = true;
  try {
    token.value = (await api.oauth2Token(currentId(), props.itemId, props.auth, ws.activeEnvId, true)).token;
    toast('Token received', token.value.scope ? `Scope: ${token.value.scope}` : undefined);
  } catch (e) {
    toastError('No token', e);
  } finally {
    fetching.value = false;
  }
}

async function clearToken() {
  await api.oauth2Clear(currentId(), props.itemId, props.auth, ws.activeEnvId);
  token.value = null;
}

watch(() => [props.auth.type, props.auth.fields.tokenUrl, props.auth.fields.clientId, props.auth.fields.grantType, props.auth.fields.scope], refreshToken, { immediate: true });
</script>

<template>
  <div class="auth">
    <div class="row">
      <span class="label">Type</span>
      <Picker :model-value="auth.type" :options="types" aria-label="Authentication type" class="type" @update:model-value="(v) => (auth.type = v)" />
    </div>
    <p v-if="auth.type === 'inherit'" class="note">
      <template v-if="inherited && inherited.type !== 'none'">Uses <b>{{ authLabel(inherited.type) }}</b> from {{ inherited.from }}.</template>
      <template v-else>No folder or collection above sets authentication, so none is sent.</template>
    </p>
    <p v-else-if="auth.type === 'none'" class="note">No authentication is sent, even if a folder or collection sets one.</p>
    <div v-for="field in visible" :key="field.name" class="row">
      <label class="label" :for="`auth-${field.name}`">{{ field.label }}</label>
      <div class="input">
        <Picker
          v-if="field.options"
          :model-value="f(field.name) || defaultOption(field)"
          :options="field.options"
          :aria-label="field.label"
          @update:model-value="(v) => set(field.name, v)"
        />
        <div v-else class="with-eye">
          <VarInput
            :id="`auth-${field.name}`"
            input-class="field mono"
            :type="field.secret && !shown[field.name] ? 'password' : 'text'"
            :model-value="f(field.name)"
            :placeholder="field.placeholder"
            :aria-label="field.label"
            @update:model-value="(v) => set(field.name, v)"
          />
          <button v-if="field.secret" class="btn ghost sm icon eye" @mousedown.prevent :aria-label="shown[field.name] ? 'Hide' : 'Show'" @click="shown[field.name] = !shown[field.name]">
            <Icon :path="shown[field.name] ? mdiEyeOffOutline : mdiEyeOutline" :size="14" />
          </button>
        </div>
        <span v-if="field.hint" class="hint">{{ field.hint }}</span>
      </div>
    </div>
    <div v-if="auth.type === 'oauth2'" class="token">
      <button class="btn" :disabled="fetching" @click="getToken">{{ fetching ? 'Getting a token…' : 'Get new token' }}</button>
      <template v-if="token">
        <span class="muted">
          Token <span class="mono">{{ token.accessToken.slice(0, 12) }}…</span>
          <template v-if="token.expiresAt">
            <span class="vsep" aria-hidden="true" />{{ token.expiresAt > Date.now() ? 'expires ' + relativeTime(token.expiresAt).replace(' ago', '') : 'expired' }}
          </template>
          <template v-if="token.refreshToken"><span class="vsep" aria-hidden="true" />refreshable</template>
        </span>
        <button class="link" @click="clearToken">Forget</button>
      </template>
      <span v-else class="faint">No token yet: one is fetched when you send.</span>
    </div>
  </div>
</template>

<style scoped>
.auth {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: 720px;
}
.row {
  display: grid;
  grid-template-columns: 170px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
}
.label {
  color: var(--text-2);
  padding-top: 6px;
}
/* Picker draws its button outside this component's scope */
:deep(.type) {
  width: 240px;
}
.input {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.input .btn.picker {
  width: 100%;
  max-width: 360px;
}
.with-eye {
  position: relative;
  display: flex;
}
.with-eye :deep(.field) {
  flex: 1;
  padding-right: 32px;
}
.eye {
  position: absolute;
  right: 3px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-3);
}
.hint {
  color: var(--text-3);
  font-size: var(--fs-sm);
}
.note {
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  padding-left: 182px;
}
.token {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-left: 182px;
  flex-wrap: wrap;
  font-size: var(--fs-sm);
}
</style>
