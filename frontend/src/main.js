import {createApp} from 'vue';import{createRouter,createWebHistory}from'vue-router';
import '@fontsource/inter/latin-400.css';import '@fontsource/inter/latin-500.css';import '@fontsource/inter/latin-600.css';
import App from './App.vue';import UserLayout from './layouts/UserLayout.vue';import AdminLayout from './layouts/AdminLayout.vue';
import Home from './views/Home.vue';import Creator from './views/Creator.vue';import Admin from './views/Admin.vue';import Login from './views/Login.vue';import AdminLogin from './views/AdminLogin.vue';import Song from './views/Song.vue';import Library from './views/Library.vue';import Playlists from './views/Playlists.vue';import Playlist from './views/Playlist.vue';import Messages from './views/Messages.vue';import Audits from './views/Audits.vue';import Users from './views/Users.vue';import Online from './views/Online.vue';
import{session,adminSession}from'./api';import'./style.css';
import Mv from './views/Mv.vue';
import Profile from './views/Profile.vue';import Singers from './views/Singers.vue';
const router=createRouter({history:createWebHistory(),scrollBehavior(to,from,saved){if(saved)return saved;if(to.path.startsWith('/mv/')||to.path.startsWith('/track/'))return{top:0};},routes:[
 {path:'/',component:UserLayout,children:[{path:'',component:Home},{path:'login',component:Login},{path:'studio',component:Creator,meta:{auth:true}},{path:'profile',component:Profile,meta:{auth:true}},{path:'singers',component:Singers},{path:'singer/:id',component:Singers},{path:'song/:id',component:Song},{path:'track/:trackId',alias:'mv/:trackId',component:Mv},{path:'library',component:Library,meta:{auth:true}},{path:'playlists',component:Playlists},{path:'online',component:Online},{path:'playlist/:id',component:Playlist},{path:'messages',component:Messages,meta:{auth:true}},{path:'audits',component:Audits,meta:{auth:true}}]},
 {path:'/admin/login',component:AdminLogin},
 {path:'/admin',component:AdminLayout,meta:{admin:true},children:[{path:'',redirect:'/admin/reviews/songs'},{path:'reviews/:type',component:Admin},{path:'audits',component:Audits,props:{admin:true}},{path:'users',component:Users}]},
 {path:'/:pathMatch(.*)*',redirect:'/'}
]});
router.beforeEach(to=>{if(to.meta.admin&&!adminSession.user)return{path:'/admin/login',query:{next:to.fullPath}};if(to.meta.auth&&!session.user)return{path:'/login',query:{next:to.fullPath}};});
createApp(App).use(router).mount('#app');
