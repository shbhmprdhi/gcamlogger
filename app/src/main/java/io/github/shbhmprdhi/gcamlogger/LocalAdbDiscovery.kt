package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Discover advertised ports, never connect to another device. No port scanning. */
object LocalAdbDiscovery {
    const val LOOPBACK = "127.0.0.1"
    const val PAIRING = "_adb-tls-pairing._tcp."
    const val CONNECT = "_adb-tls-connect._tcp."

    @Suppress("DEPRECATION")
    fun wifiAssociated(context:Context):Boolean {
        val cm=context.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
        }
    }

    private fun ownAddresses(context:Context):Set<InetAddress> {
        val result=mutableSetOf<InetAddress>()
        val cm=context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.forEach { network ->
            cm.getLinkProperties(network)?.linkAddresses?.forEach { result.add(it.address) }
        }
        runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces()).forEach { iface ->
                result.addAll(Collections.list(iface.inetAddresses))
            }
        }
        return result
    }

    @Suppress("DEPRECATION")
    fun discover(context:Context,type:String):Int? {
        require(type==PAIRING || type==CONNECT)
        val nsd=context.getSystemService(NsdManager::class.java)
        val own=ownAddresses(context)
        val done=CountDownLatch(1)
        val found=AtomicInteger(0)
        val resolving=AtomicBoolean(false)
        val started=AtomicBoolean(false)
        val listener=object:NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType:String){started.set(true)}
            override fun onDiscoveryStopped(serviceType:String){done.countDown()}
            override fun onStartDiscoveryFailed(serviceType:String,errorCode:Int){done.countDown()}
            override fun onStopDiscoveryFailed(serviceType:String,errorCode:Int){done.countDown()}
            override fun onServiceLost(serviceInfo:NsdServiceInfo){}
            override fun onServiceFound(serviceInfo:NsdServiceInfo){
                if(done.count==0L || !resolving.compareAndSet(false,true)) return
                try {
                    nsd.resolveService(serviceInfo,object:NsdManager.ResolveListener{
                        override fun onResolveFailed(info:NsdServiceInfo,errorCode:Int){resolving.set(false)}
                        override fun onServiceResolved(info:NsdServiceInfo){
                            val addresses=if(android.os.Build.VERSION.SDK_INT>=34) info.hostAddresses else listOfNotNull(info.host)
                            // Resolved addresses are only used to identify our own advertisement.
                            // All actual ADB traffic always uses the IPv4 loopback address.
                            if(addresses.any { it.isLoopbackAddress || it in own } && info.port in 1..65535){
                                found.compareAndSet(0,info.port)
                                done.countDown()
                            }
                            resolving.set(false)
                        }
                    })
                }catch(_:Exception){resolving.set(false)}
            }
        }
        try {
            nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener)
            done.await(8,TimeUnit.SECONDS)
            return found.get().takeIf{it>0}
        }finally{
            runCatching{nsd.stopServiceDiscovery(listener)}
        }
    }
}
