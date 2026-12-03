package com.dotmarketing.quartz;

import com.dotcms.util.CloseUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.microsoft.sqlserver.jdbc.ISQLServerConnection;
import com.rainerhahnekamp.sneakythrow.Sneaky;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.quartz.JobDetail;
import org.quartz.JobPersistenceException;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.SchedulerConfigException;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.core.SchedulingContext;
import org.quartz.impl.jdbcjobstore.JobStoreCMT;
import org.quartz.impl.jdbcjobstore.UpdateLockRowSemaphore;
import org.quartz.spi.ClassLoadHelper;
import org.quartz.spi.SchedulerSignaler;
import org.quartz.utils.ConnectionProvider;
import org.quartz.utils.DBConnectionManager;

/**
 *
 * @author root
 * @since Mar 22nd, 2012
 */
public class DotJobStore extends JobStoreCMT {

	/**
	 * Stores a new job and its trigger in one transaction, so a trigger that cannot be stored (for
	 * example one whose name is too long) does not leave the job saved without it. The store's managed
	 * connections run with auto-commit on, which would commit the job before the trigger is written;
	 * this uses the store's own transaction instead, as Quartz does when it acquires triggers.
	 *
	 * @param ctxt       the scheduling context
	 * @param newJob     the job to store
	 * @param newTrigger the trigger that fires the job
	 * @throws ObjectAlreadyExistsException when a job or trigger with the same name and group exists
	 * @throws JobPersistenceException      when either cannot be stored; nothing is kept
	 */
	@Override
	public void storeJobAndTrigger(final SchedulingContext ctxt, final JobDetail newJob, final Trigger newTrigger)
			throws ObjectAlreadyExistsException, JobPersistenceException {
		if (newJob.isVolatile() && !newTrigger.isVolatile()) {
			final JobPersistenceException e = new JobPersistenceException(
					"Cannot associate non-volatile trigger with a volatile job!");
			e.setErrorCode(SchedulerException.ERR_CLIENT_ERROR);
			throw e;
		}
		executeInNonManagedTXLock(isLockOnInsert() ? LOCK_TRIGGER_ACCESS : null, conn -> {
			storeJob(conn, ctxt, newJob, false);
			storeTrigger(conn, ctxt, newTrigger, newJob, false, STATE_WAITING, false, false);
		});
	}

	/**
	 * Saves an existing job with new settings and replaces its trigger, or adds the trigger when the
	 * job has none, in one transaction. A trigger that cannot be stored (for example one whose cron
	 * expression is longer than its column) leaves the job as it was instead of keeping the new
	 * settings with the old schedule. The scheduler is told about the new schedule once the
	 * transaction commits.
	 *
	 * @param job        the job to save, replacing the stored one of the same name and group
	 * @param trigger    the trigger that fires the job; its first fire time must already be computed
	 * @param updateOnly {@code true} to save only if the job still exists when the transaction runs,
	 *                   so a job another request deleted is not created again
	 * @throws JobNotFoundException    when {@code updateOnly} is set and the job no longer exists
	 * @throws JobPersistenceException when either cannot be stored, or the trigger belongs to another
	 *                                 job; nothing is kept
	 */
	public void replaceJobAndTrigger(final JobDetail job, final Trigger trigger, final boolean updateOnly)
			throws JobPersistenceException {
		final SchedulingContext ctxt = new SchedulingContext();
		ctxt.setInstanceId(getInstanceId());
		executeInNonManagedTXLock(LOCK_TRIGGER_ACCESS, conn -> {
			// Quartz deletes a job under the same lock, so the job cannot go between this check and the write
			if (updateOnly && !jobExists(conn, job.getName(), job.getGroup())) {
				throw new JobNotFoundException(job.getName(), job.getGroup());
			}
			storeJob(conn, ctxt, job, true);
			if (!replaceTrigger(conn, ctxt, trigger.getName(), trigger.getGroup(), trigger)) {
				storeTrigger(conn, ctxt, trigger, job, false, STATE_WAITING, false, false);
			}
			signalSchedulingChangeOnTxCompletion(trigger.getNextFireTime() == null ? 0L : trigger.getNextFireTime().getTime());
		});
	}

	/**
	 * Returns the job store of the running scheduler. Quartz does not expose its job store through
	 * the {@link org.quartz.Scheduler} interface, so the store records itself when it starts.
	 *
	 * @return the job store
	 * @throws JobPersistenceException when the scheduler has not started its job store
	 */
	public static DotJobStore getInstance() throws JobPersistenceException {
		final DotJobStore store = instance;
		if (store == null) {
			throw new JobPersistenceException("The Quartz job store has not been initialized");
		}
		return store;
	}

	// prune: one scheduler per JVM; holds the last initialized store
	private static volatile DotJobStore instance;

	public static final String TX_DATA_SOURCE_PREFIX = "TxDataSource.";

	public static final String NON_TX_DATA_SOURCE_PREFIX = "NonTxDataSource.";

	private DataSource dataSource;

	public void initialize(ClassLoadHelper loadHelper, SchedulerSignaler signaler)
	    throws SchedulerConfigException {

		this.dataSource = DbConnectionFactory.getDataSource();

		setDataSource(TX_DATA_SOURCE_PREFIX + getInstanceName());
		setDontSetAutoCommitFalse(true);

		String serverName = APILocator.getServerAPI().readServerId();
		if(!UtilMethods.isSet(serverName)){
			serverName = "dotCMSServer";
		}
		setInstanceId(serverName);

		DBConnectionManager.getInstance().addConnectionProvider(
				TX_DATA_SOURCE_PREFIX + getInstanceName(),
				new ConnectionProvider() {
					public Connection getConnection() throws SQLException {
						return dataSource.getConnection();
					}
					public void shutdown() {
						// Do nothing - a Spring-managed DataSource has its own lifecycle.
					}
				}
		);

		final DataSource nonTxDataSourceToUse = this.dataSource;

		setNonManagedTXDataSource(NON_TX_DATA_SOURCE_PREFIX + getInstanceName());

		DBConnectionManager.getInstance().addConnectionProvider(
				NON_TX_DATA_SOURCE_PREFIX + getInstanceName(),
				new ConnectionProvider() {
					public Connection getConnection() throws SQLException {
						Connection c = nonTxDataSourceToUse.getConnection();
						if (ISQLServerConnection.TRANSACTION_READ_COMMITTED != c.getTransactionIsolation()) {
							c.setTransactionIsolation(ISQLServerConnection.TRANSACTION_READ_COMMITTED);
						}
						return  c;
					}
					public void shutdown() {
						// Do nothing - a Spring-managed DataSource has its own lifecycle.
					}
				}
		);


		//Set lock handler because of http://jira.opensymphony.com/browse/QUARTZ-497
		if (DbConnectionFactory.isMySql()) {
			tablePrefix = tablePrefix.toLowerCase();

			setLockHandler( new DotSelectLockRowSemaphore( tablePrefix ) );

		} else if (DbConnectionFactory.isMsSql()) {

			//https://github.com/dotCMS/core/tree/issue-10331-fix-snapshot-isolation-exception-on-quartz
			setLockHandler(
				new DotSelectLockRowSemaphore(tablePrefix,
					"SELECT * FROM {0}LOCKS WITH (UPDLOCK ROWLOCK) WHERE LOCK_NAME = ?"
				)
			);

		} else if (DbConnectionFactory.isOracle()) {

			UpdateLockRowSemaphore updateLockHandler = new UpdateLockRowSemaphore();
			updateLockHandler.setUpdateLockRowSQL("UPDATE {0}LOCKS SET LOCK_NAME = LOCK_NAME WHERE LOCK_NAME = ?");
			updateLockHandler.setTablePrefix(tablePrefix);

			setLockHandler( updateLockHandler );
		}


		//Set driver delegate class because of http://jira.dotmarketing.net/browse/DOTCMS-6699
		String driverClass = Config.getStringProperty("QUARTZ_DRIVER_CLASS", "");
		if(UtilMethods.isSet(driverClass) && driverClass.trim().length()>1){
			try {
				setDriverDelegateClass(driverClass);
			} catch (Exception e) {
				Logger.info(this, e.getMessage());
			}
		}else if (DbConnectionFactory.isMySql()) {
			try {
				setDriverDelegateClass("com.dotmarketing.quartz.MySQLJDBCDelegate");
			} catch (Exception e) {
				Logger.info(this, e.getMessage());
			}
		} else if (DbConnectionFactory.isPostgres()) {
			try {
				setDriverDelegateClass("org.quartz.impl.jdbcjobstore.PostgreSQLDelegate");
			} catch (Exception e) {
				Logger.info(this, e.getMessage());
			}
		} else if (DbConnectionFactory.isMsSql()) {
			try {
				setDriverDelegateClass("org.quartz.impl.jdbcjobstore.DotMSSQLDelegate");
			} catch (Exception e) {
				Logger.info(this, e.getMessage());
			}
		} else if (DbConnectionFactory.isOracle()) {
			try {
				setDriverDelegateClass("org.quartz.impl.jdbcjobstore.oracle.OracleDelegate");
			} catch (Exception e) {
				Logger.info(this, e.getMessage());
			}
		}

		super.initialize(loadHelper, signaler);
		instance = this;
	}

	protected void closeConnection(final Connection conn) {
	    if(DbConnectionFactory.connectionExists()) {
	        final Connection conn2 = DbConnectionFactory.getConnection();
	        if(conn == conn2) {
	            Logger.warnAndDebug(this.getClass(), new DotRuntimeException("Quartz using a dotCMS connection, should not be.  Closing"));
	            DbConnectionFactory.closeSilently();
	        }
	    }
	    CloseUtils.closeQuietly(conn);

	}

}
