import type {ManagementPage} from '@/api/management-types';
import {ROUTES} from './nav';
import {datetime} from '@shared/utils/datetime';
export function managementGo(page:keyof typeof ROUTES,params:Record<string,string|undefined>={}) {
 const query=Object.entries(params).filter(([,v])=>v!==undefined).map(([k,v])=>encodeURIComponent(k)+'='+encodeURIComponent(v!)).join('&');
 uni.navigateTo({url:ROUTES[page]+(query?'?'+query:'')});
}
export function managementTime(value?:string){if(!value)return '—';const timestamp=new Date(value).getTime();return Number.isFinite(timestamp)?datetime(timestamp):'—';}
/** 管理接口的一页叫 items，分页器认 records */
export async function managementRecords<T>(page:Promise<ManagementPage<T>>){const {items,nextCursor}=await page;return {records:items,nextCursor};}
