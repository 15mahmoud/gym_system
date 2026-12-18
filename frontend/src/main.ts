import 'zone.js';
import { provideZoneChangeDetection } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { App } from './app';
bootstrapApplication(App,{providers:[provideZoneChangeDetection({eventCoalescing:true}),provideHttpClient()]}).catch(console.error);
