package com.jobos.common.performance;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ReadCoalescerTest {
    @Test void sequentialRequestsNeverReuseCompletedValue() {
        var reads=new ReadCoalescer<String,Integer>();
        var count=new AtomicInteger();
        assertEquals(1,reads.read("tenant-a:filter",count::incrementAndGet));
        assertEquals(2,reads.read("tenant-a:filter",count::incrementAndGet));
    }
    @Test void laterCallCannotJoinReadAlreadyInProgress() throws Exception {
        var reads=new ReadCoalescer<String,Integer>();
        var count=new AtomicInteger();
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        try(var callers=Executors.newFixedThreadPool(2)){
            var first=callers.submit(()->reads.read("same-key",()->{
                int n=count.incrementAndGet();
                started.countDown();
                try { if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("test timed out"); }
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                return n;
            }));
            try {
                assertTrue(started.await(5,TimeUnit.SECONDS));
                var later=callers.submit(()->reads.read("same-key",count::incrementAndGet));
                release.countDown();
                assertEquals(1,first.get(5,TimeUnit.SECONDS));
                assertEquals(2,later.get(5,TimeUnit.SECONDS));
            } finally {release.countDown();}
        }
    }
    @Test void tenantAndFilterKeysDoNotShareResponses() throws Exception {
        var reads=new ReadCoalescer<String,String>();
        try(var callers=Executors.newFixedThreadPool(8)){
            var futures=new java.util.ArrayList<Future<String>>();
            for(int i=0;i<64;i++){
                String key="tenant-"+(i%4)+":filter-"+(i%3);
                futures.add(callers.submit(()->reads.read(key,()->key)));
            }
            for(int i=0;i<futures.size();i++)
                assertEquals("tenant-"+(i%4)+":filter-"+(i%3),futures.get(i).get(5,TimeUnit.SECONDS));
        }
    }
    @Test void failedQueryDoesNotPoisonFutureReads(){
        var reads=new ReadCoalescer<String,String>();
        assertThrows(IllegalStateException.class,()->reads.read("key",()->{throw new IllegalStateException("db down");}));
        assertEquals("fresh",reads.read("key",()->"fresh"));
    }
    @Test void queuedIdenticalReadsReduceQueryExecutions() throws Exception {
        var reads=new ReadCoalescer<String,Integer>();
        var count=new AtomicInteger();
        var ready=new CountDownLatch(16);
        var go=new CountDownLatch(1);
        try(var callers=Executors.newFixedThreadPool(16)){
            var futures=new java.util.ArrayList<Future<Integer>>();
            for(int i=0;i<16;i++) futures.add(callers.submit(()->{
                ready.countDown();go.await();
                return reads.read("one-key",()->{
                    int n=count.incrementAndGet();
                    try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                    return n;
                });
            }));
            try{
                assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();
                for(var f:futures) assertTrue(f.get(5,TimeUnit.SECONDS)>0);
                assertTrue(count.get()<16);
            }finally{go.countDown();}
        }
    }
}
