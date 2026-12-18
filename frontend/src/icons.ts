import {Component, Input} from '@angular/core';
const paths: Record<string,string> = {
 overview:'M3 3h7v9H3z M14 3h7v5h-7z M14 12h7v9h-7z M3 16h7v5H3z',
 members:'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M16 3.1a4 4 0 0 1 0 7.8 M22 21v-2a4 4 0 0 0-3-3.9 M13 7a4 4 0 1 1-8 0a4 4 0 0 1 8 0',
 memberships:'M15 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h8l5 5v3 M13 3v6h5 M7 12h5 M7 16h5 M16 17l2 2 4-4',
 plans:'M12 2 2 7l10 5 10-5-10-5z M2 12l10 5 10-5 M2 17l10 5 10-5',
 checkins:'M5 12l4 4L19 6 M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11',
 finance:'M20 8V6a2 2 0 0 0-2-2H5a2 2 0 0 0 0 4h15a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6 M22 12h-5a2 2 0 0 0 0 4h5',
 classes:'M8 2v4 M16 2v4 M3 10h18 M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2 M8 15h2 M14 15h2',
 staff:'M12 22s7-3 7-10V5l-7-3-7 3v7c0 7 7 10 7 10 M9 12l2 2 4-4',
 plus:'M12 5v14 M5 12h14', search:'M11 19a8 8 0 1 0 0-16a8 8 0 0 0 0 16z M21 21l-4.4-4.4',
 globe:'M12 22a10 10 0 1 0 0-20a10 10 0 0 0 0 20z M2 12h20 M12 2a17 17 0 0 1 0 20 M12 2a17 17 0 0 0 0 20',
 logout:'M10 17l5-5-5-5 M15 12H3 M12 3h6a3 3 0 0 1 3 3v12a3 3 0 0 1-3 3h-6',
 phone:'M8 2h8a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z M11 18h2', menu:'M4 6h16 M4 12h16 M4 18h16', close:'M6 6l12 12 M18 6 6 18',
 up:'M7 17 17 7 M7 7h10v10', arrow:'M4 12h15 M13 6l6 6-6 6',
 clock:'M22 12a10 10 0 1 1-20 0a10 10 0 0 1 20 0 M12 6v6l4 2',
 trend:'m3 17 6-6 4 4 8-8 M15 7h6v6', bell:'M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9 M10 21h4', upload:'M12 16V4 M7 9l5-5 5 5 M4 16v4h16v-4', download:'M12 3v12 M7 10l5 5 5-5 M4 16v4h16v-4',
 edit:'m15 5 4 4 M4 20l4-1L20 7l-4-4L4 15z', archive:'M4 8v12h16V8 M2 3h20v5H2z M9 12h6',
 empty:'M4 5h16l2 8v6H2v-6l2-8z M2 13h6l2 3h4l2-3h6',
 alert:'M12 3 2 20h20L12 3z M12 9v5 M12 17h.01', check:'m5 12 4 4L19 6',
 refresh:'M20 7v5h-5 M4 17v-5h5 M5 9a8 8 0 0 1 13-3l2 6 M4 12l2 6a8 8 0 0 0 13-3',
 bolt:'m13 2-9 12h7l-1 8 10-12h-7l1-8z',
 pause:'M8 5v14 M16 5v14', play:'m8 5 12 7-12 7z'
};
@Component({selector:'gym-icon',template:'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path [attr.d]="path()"/></svg>',styles:[':host{display:inline-flex;flex-shrink:0;width:1.15em;height:1.15em;vertical-align:middle}svg{width:100%;height:100%}']})
export class Icon {@Input({required:true}) name=''; path(){return paths[this.name] || paths['bolt'];}}
