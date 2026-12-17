import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './App.vue'

const pinia = createPinia()
const app = createApp(App)
app.use(pinia)
// Direkt in Nextclouds Layout-Container `#content` einhängen (siehe templates/main.php) — so sitzt
// NcContent (`#content-vue`) exakt dort, wo Nextcloud-Core-Apps ihren Inhalt rendern, und erbt
// Dark Theme, Hintergrund-Blur und Abstände wie alle anderen Apps.
app.mount('#content')
