import {REJECTED_CODES} from '@ai-shop/core/pending-command';
import {ApiError} from '@shared/net/http-client';
/** Only definitive validation/authority/conflict replies. Transport and server failures remain uncertain. */
export function definiteGovernanceRejection(error:unknown):boolean {
 return error instanceof ApiError && REJECTED_CODES.includes(error.code);
}
