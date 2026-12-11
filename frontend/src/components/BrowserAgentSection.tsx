import {useState} from "react";
import {useQuery,useMutation,useQueryClient} from "@tanstack/react-query";
import {getBrowserAgentStatus,getLocalBrowserHelperStatus,connectCurrentBrowser,revokeBrowserAgent,browserConnectError,openBrowserPermissionSettings} from "../api/browserAgent";
import {apiErrorMessage} from "../api/errors";

export function BrowserAgentSection(){
  const client=useQueryClient();
  const [confirmRevoke,setConfirmRevoke]=useState(false);
  const status=useQuery({queryKey:["browser-agent-status"],queryFn:getBrowserAgentStatus,refetchInterval:3000});
  const helper=useQuery({queryKey:["browser-helper-status"],queryFn:getLocalBrowserHelperStatus,retry:false,refetchInterval:5000});
  const refresh=()=>client.invalidateQueries({queryKey:["browser-agent-status"]});
  const connect=useMutation({mutationFn:connectCurrentBrowser,onSuccess:refresh,onSettled:refresh});
  const revoke=useMutation({mutationFn:revokeBrowserAgent,onSuccess:async()=>{setConfirmRevoke(false);connect.reset();await refresh();}});
  const permission=useMutation({mutationFn:openBrowserPermissionSettings});
  const error=connect.error??revoke.error??permission.error??status.error;
  return <section className="mb-10 rounded-lg border border-ink-700 bg-ink-900 p-5 space-y-4">
    <h2 className="text-sm font-semibold text-mist-300 uppercase tracking-wide">Connect your browser</h2>
    <p className="text-sm text-mist-300">Normal Apply and Beast Mode use your signed-in Chrome browser. No terminal, token or account ID needed.</p>
    {status.isPending&&<p className="text-sm">Checking connection...</p>}
    {status.data&&!status.data.enabled&&<p className="text-sm text-yellow-400">Browser connections are disabled by the server.</p>}
    {status.data?.online?<p className="text-sm text-green-400">Desktop connected. Approve Chrome's permission prompt if requested.</p>:
      <div className="space-y-2">
        {helper.isError&&<p className="text-xs text-yellow-400">Open Connect JobOS Browser from your Windows desktop if the local helper isn't running.</p>}
        {helper.data&&!helper.data.browserPermissionEnabled&&<div className="space-y-2"><p className="text-xs text-yellow-400">Enable Chrome remote debugging once, then connect your browser.</p><button type="button" onClick={()=>permission.mutate()} disabled={permission.isPending} className="text-xs text-signal-400 underline">Open Chrome permission settings</button></div>}
        <button type="button" disabled={connect.isPending||!status.data?.enabled} onClick={()=>connect.mutate()} className="rounded bg-signal-400 px-4 py-2 text-sm font-semibold text-ink-950 disabled:opacity-50">{connect.isPending?"Connecting...":"Connect browser"}</button>
      </div>}
    {error&&<p role="alert" className="text-sm text-red-400">{apiErrorMessage(error,browserConnectError(error))}</p>}
    {status.data?.paired&&(!confirmRevoke?<button type="button" className="text-xs underline text-mist-300" onClick={()=>setConfirmRevoke(true)}>Disconnect device</button>:<div className="space-y-2"><p className="text-xs text-yellow-400">Verify any unfinished application before disconnecting. An employer action in progress cannot be recalled.</p><button type="button" className="text-xs text-red-400 underline" disabled={revoke.isPending} onClick={()=>revoke.mutate()}>Confirm disconnect</button><button type="button" className="ml-3 text-xs underline" onClick={()=>setConfirmRevoke(false)}>Cancel</button></div>)}
  </section>;
}
