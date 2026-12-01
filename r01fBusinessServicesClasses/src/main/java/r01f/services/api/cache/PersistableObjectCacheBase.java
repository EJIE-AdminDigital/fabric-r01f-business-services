package r01f.services.api.cache;

import java.io.Serializable;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.cache.RemovalListener;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListenableFutureTask;

import jakarta.inject.Provider;
import lombok.Getter;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import r01f.model.PersistableModelObject;
import r01f.model.security.context.SecurityContext;
import r01f.oids.PersistableObjectOID;
import r01f.service.ServiceHandler;
import r01f.services.interfaces.CRUDServicesForModelObject;
import r01f.types.TimeLapse;

/**
 * A cache for objects
 * It contains just cache for the objects in contrast with {@link AllPersistableObjectsCacheBase} that contains TWO levels of cache:
 * 
 * The object cache:
 * 	- EXPIRES time after being cached (so they disappear from the cache and are retrieved again when needed)
 * 	- Are REFRESHED time after being cached (so they are reloaded in the cache if they have been updated in the DB since they were cached)
 * 
 * usage: just extend
 * <pre class='brush:java'>
 *		@Slf4j
 *		public class SampleObjCache
 *		     extends PersistableObjectCacheBase<SampleObjOID,SampleObj> {
 *
 *			public SampleObjCache(// the system security context provider needed for the cache
 *								  final Provider<SecurityContext> securityContextProvider,
 *								  final DN00CRUDServicesForClientApp clientAppCRUD,final DN00FindServicesForClientApp clientAppFind) {
 *				super(SampleObj.class,
 *					  securityContextProvider,
 *					  clientAppCRUD,clientAppFind);
 *			}
 *			public Collection<SampleObjOID> getClientAppOids() {
 *				return _getPersistableObjectsOids();
 *			}
 *			public Collection<SampleObj> getAllClientApps() {
 *				return _getAllPersistableObjects();
 *			}
 *			public SampleObj getClientApp(final SampleObjOID clientApp) {
 *				return _getPersistableObject(clientApp);
 *			}
 *		}
 * </pre>
 */
@Slf4j
public abstract class PersistableObjectCacheBase<O extends PersistableObjectOID,M extends PersistableModelObject<O>>
    	   implements ServiceHandler {
/////////////////////////////////////////////////////////////////////////////////////////
//	CONSTANTS
/////////////////////////////////////////////////////////////////////////////////////////	
	public static final TimeLapse OBJ_CACHE_ITEM_EXPIRE_INTERVAL = TimeLapse.createFor("5min");
	public static final TimeLapse OBJ_CACHE_ITEM_REFRESH_INTERVAL = TimeLapse.createFor("5min");
/////////////////////////////////////////////////////////////////////////////////////////
//	FIELDS
/////////////////////////////////////////////////////////////////////////////////////////	
	protected final Class<M> _modelObjectType;
	/**
	 * A cache of the objs (e.g. the admin's host) 
	 */
	protected final LoadingCache<O,PersistableCacheEntry> _objCache;
	/**
	 * A scheduler for periodic tasks related to cache.
	 */
	protected final ScheduledExecutorService _scheduler;		
	
	protected final Provider<SecurityContext> _securityContextProvider;
	protected final CRUDServicesForModelObject<O,M> _crud;
/////////////////////////////////////////////////////////////////////////////////////////
//	CONSTRUCTOR
/////////////////////////////////////////////////////////////////////////////////////////
	protected <CRUD extends CRUDServicesForModelObject<O,M>> PersistableObjectCacheBase(final Class<M> modelObjectType,
					   																    // the system security context provider needed for the cache
																						final Provider<SecurityContext> securityContextProvider,
																						// the CRUD services
																						final CRUD crud) {
		this(modelObjectType,
			 Executors.newSingleThreadScheduledExecutor(),	// TODO is this a good idea? maybe the executor service should be injected instead of created here
			 securityContextProvider,
			 crud);
	}
	protected <CRUD extends CRUDServicesForModelObject<O,M>> PersistableObjectCacheBase(final Class<M> modelObjectType,
					   																	// the scheduled executor service for periodic tasks related to cache
					   																	final ScheduledExecutorService executorService,
					   																    // the system security context provider needed for the cache
																						final Provider<SecurityContext> securityContextProvider,
																						// the CRUD services
																						final CRUD crud) {
		_modelObjectType = modelObjectType;
		_scheduler = executorService;
		_securityContextProvider = securityContextProvider;
		_crud = crud;
		
		// create the cache
		// see: https://github.com/google/guava/wiki/CachesExplained
		RemovalListener<O,PersistableCacheEntry> cacheRemovalListener = null;
		cacheRemovalListener = notif -> log.warn("[{} cache] > remove obj cached at {} because {}",
												 _modelObjectType.getSimpleName(),
				 								 notif.getValue().getCachedAt(),notif.getCause());
		_objCache = CacheBuilder.newBuilder()
								.maximumSize(100)							
								// expiration
								//		- expireAfterWrite: the cache entry is removed from the cache after the specified time has passed since it was cached (e.g. 5 minutes)
								//		- refreshAfterWrite: the cache entry is refreshed (reloaded) after the specified time has passed since it was cached (e.g. 5 minutes)
								.expireAfterWrite(OBJ_CACHE_ITEM_EXPIRE_INTERVAL.asMinutes(),TimeUnit.MINUTES)		
								.removalListener(cacheRemovalListener)								
								.refreshAfterWrite(OBJ_CACHE_ITEM_REFRESH_INTERVAL.asMinutes(),TimeUnit.MINUTES)
								// build the cache with a loader that loads the obj for a given oid
								.build(new CacheLoader<O,PersistableCacheEntry>() {
												private final SecurityContext _securityContext = _securityContextProvider.get();
												
												@Override
												public PersistableCacheEntry load(final O key) { // no checked exception
													return _loadObjectBy(_securityContext,
																		 key);
												}
												@Override
												public ListenableFuture<PersistableCacheEntry> reload(final O key,
																							   		 	  final PersistableCacheEntry prevObj) {
													// [1] - Get the time when the cached obj record was last updated AFTER being cached 
													Instant lastUpdateDate = _crud.getLastUpdateDate(_securityContext,
																									 prevObj.getObj().getOid())
																				  .getOrNull();
													if (lastUpdateDate == null) {
														log.warn("[{} cache]: cannot get the last update date for key={}... maybe the record was deleted",
																 _modelObjectType.getSimpleName(),
																 key);
														return Futures.immediateFuture(prevObj);
													}
													log.info("[{} cache]: reload / refresh key={} cache (stored time-stamp={} actual time-stamp={}",
															 _modelObjectType.getSimpleName(),
															 key,
															 prevObj.getLastUpdatedAt(),lastUpdateDate);
													
													// [2] - Return a future that reloads the obj
													if (prevObj.needsReloadIfLastUpdatedAt(lastUpdateDate)) {
														ListenableFutureTask<PersistableCacheEntry> task = null; 
														task = ListenableFutureTask.create(() -> _loadObjectBy(_securityContext,
																								  			   key));	// Callable													
														// load in a new thread > ASYNC
														// (the data will be available next time the obj is required)
														_scheduler.execute(task);	// Executors.newSingleThreadExecutor()
																 					//			.execute(task);
														return task;
													} 
													// no need to refresh: return a "fake" future
													log.info("[{} cache]: cached obj key={} info does NOT needs to be reloaded",
															 _modelObjectType.getSimpleName(),
															 key);
													return Futures.immediateFuture(prevObj);
												}
												private PersistableCacheEntry _loadObjectBy(final SecurityContext securityContext,
																						 			final O key) {
													log.info("[{} cache]: load obj for key={} (an expensive operation)",
															 _modelObjectType.getSimpleName(),
															 key);
													
												    M obj = _crud.load(securityContext,
																	   key)
												    			 .getOrThrow();
													return new PersistableCacheEntry(obj);	
												}
									   });
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	ACCESSORS
/////////////////////////////////////////////////////////////////////////////////////////	
	/**
	 * Loads the object for the given oid 
	 * if the object is cached, it is returned from the cache, otherwise it is loaded from the DB and cached
	 * @param objOid
	 * @return
	 */
	protected M _getPersistableObject(final O objOid) {
		try {
			return _objCache.get(objOid)
							.getObj();
		} catch (Exception ex) {
			log.error("[{} cache]: error loading obj for oid={}: {}",
					  _modelObjectType.getSimpleName(),
					  objOid,
					  ex.getMessage(),ex);
			return null;
		}
	}
	/**
	 * Checks if the object for the given oid exists in the cache or in the DB
	 * @param objOid
	 * @return
	 */
	protected boolean _existsPersistableObject(final O objOid) {
		return _getPersistableObject(objOid) != null;
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	ServiceHandler
/////////////////////////////////////////////////////////////////////////////////////////
	@Override
	public void start() {
		// schedule the periodic refresh of the persistable objects oids list cache
		log.warn(" #### start {}", this.getClass().getName());
		// ... nothing interesting to do here: the cache is refreshed when the objects are requested
	}
	@Override
	public void stop() {
		 log.warn(" #### stop {}", this.getClass().getName());
		_scheduler.shutdown();
	}	
/////////////////////////////////////////////////////////////////////////////////////////
//	CACHE ENTRY
/////////////////////////////////////////////////////////////////////////////////////////
	@Accessors(prefix="_") 
	private class PersistableCacheEntry
	   implements Serializable {
			
		private static final long serialVersionUID = -3077860130764155886L;
		
		@Getter private final M _obj;	// TODO replace this for an object that contains the info needed to do the sync 
		@Getter private final Instant _cachedAt;
	
		PersistableCacheEntry(final M obj) {
			_obj = obj;
			_cachedAt = Instant.now();
		}
		public Instant getLastUpdatedAt() {
			return _obj.getLastUpdatedAt();
		}
		public boolean needsReloadIfLastUpdatedAt(final Instant lastUpdatedAt) {
			if (lastUpdatedAt == null) return false;	// if the record does not have a last update date, we assume it does not need to be reloaded
			return lastUpdatedAt.isAfter(this.getLastUpdatedAt());
		}
	}
}
