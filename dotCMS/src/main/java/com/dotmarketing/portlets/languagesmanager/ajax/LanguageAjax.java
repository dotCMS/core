package com.dotmarketing.portlets.languagesmanager.ajax;

import com.dotcms.repackage.org.directwebremoting.WebContextFactory;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.UserWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.portlets.languagesmanager.business.LanguageAPI;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;

import com.liferay.util.StringPool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

@Deprecated(since = "24.05", forRemoval = true)
public class LanguageAjax {

	public LanguageAPI langAPI = APILocator.getLanguageAPI();

	public List<Map<String, String>> getLanguages() throws LanguageException, DotRuntimeException, PortalException, SystemException {
	    return getLanguages(false);
	}
	
	public List<Map<String, String>> getLanguagesWithAllOption() throws LanguageException, DotRuntimeException, PortalException, SystemException {
	    return getLanguages(true);
	}

	private List<Map<String, String>> getLanguages(boolean withAllOption) throws LanguageException, DotRuntimeException, PortalException, SystemException {
		List<Language> languages =  APILocator.getLanguageAPI().getLanguages();
		ArrayList<Map<String, String>> langList = new ArrayList<> ();
		UserWebAPI uWebAPI = WebAPILocator.getUserWebAPI();
		HttpServletRequest request = WebContextFactory.get().getHttpServletRequest();

		final String sLanguage = LanguageUtil.get(uWebAPI.getLoggedInUser(request), "Language");

		// Include ALL option
		if(withAllOption) {
		    Map<String, String> map = new HashMap<>();
		    map.put("title", sLanguage);
            map.put("languageCode", StringPool.BLANK);
            map.put("language", LanguageUtil.get(uWebAPI.getLoggedInUser(request), "all"));
            map.put("countryCode", StringPool.BLANK);
            map.put("country", StringPool.BLANK);
            map.put("id", StringPool.BLANK);
            langList.add(map);
		}
		
		for (Language language : languages) {
			Map<String, String> map = new HashMap<>();
			map.put("title", sLanguage);
			map.put("languageCode", language.getLanguageCode());
			map.put("language", language.getLanguage());
			map.put("countryCode", language.getCountryCode());
			map.put("country", language.getCountry());
			map.put("id", Long.toString(language.getId()));
			langList.add(map);
		}

		return langList;

	}
}
