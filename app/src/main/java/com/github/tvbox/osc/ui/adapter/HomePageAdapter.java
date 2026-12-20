package com.github.tvbox.osc.ui.adapter;

import android.view.ViewGroup;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.fragment.app.FragmentTransaction;

import com.github.tvbox.osc.base.BaseLazyFragment;

import java.util.List;

/**
 * @user acer
 * @date 2018/12/4
 */

public class HomePageAdapter extends FragmentPagerAdapter {
    public FragmentManager fragmentManager;
    public List<BaseLazyFragment> list;
    private final long adapterId = System.nanoTime();

    public interface Creator {
        BaseLazyFragment create(int position);
    }

    private Creator creator;

    public HomePageAdapter(FragmentManager fm) {
        super(fm);
    }

    public HomePageAdapter(FragmentManager fm, List<BaseLazyFragment> list) {
        super(fm);
        this.fragmentManager = fm;
        this.list = list;
    }

    public HomePageAdapter(FragmentManager fm, List<BaseLazyFragment> list, Creator creator) {
        super(fm);
        this.fragmentManager = fm;
        this.list = list;
        this.creator = creator;
    }

    public void clear() {
        list.clear();
        notifyDataSetChanged();
    }

    public void removeAll() {
        if (list == null || fragmentManager == null) return;
        FragmentTransaction transaction = fragmentManager.beginTransaction();
        for (BaseLazyFragment fragment : list) {
            if (fragment != null && fragment.isAdded()) {
                transaction.remove(fragment);
            }
        }
        transaction.commitAllowingStateLoss();
        fragmentManager.executePendingTransactions();
        list.clear();
        notifyDataSetChanged();
    }

    @Override
    public Fragment getItem(int position) {
        BaseLazyFragment fragment = list.get(position);
        if (fragment == null && creator != null) {
            fragment = creator.create(position);
            list.set(position, fragment);
        }
        return fragment;
    }

    @Override
    public long getItemId(int position) {
        return adapterId + position;
    }

    @Override
    public int getCount() {
        return list != null ? list.size() : 0;
    }

    @Override
    public Fragment instantiateItem(ViewGroup container, int position) {
        Fragment fragment = (Fragment) super.instantiateItem(container, position);
        fragmentManager.beginTransaction().show(fragment).commitAllowingStateLoss();
        return fragment;
    }

    @Override
    public void destroyItem(ViewGroup container, int position, Object object) {
        // super.destroyItem(container, position, object);
        Fragment fragment = (Fragment) object;
        fragmentManager.beginTransaction().hide(fragment).commitAllowingStateLoss();
    }
}
